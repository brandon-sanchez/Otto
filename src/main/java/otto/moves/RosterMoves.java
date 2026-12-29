package otto.moves;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import otto.check.WeekFacts;
import otto.decisions.Pickups;
import otto.decisions.RosterPlans;
import otto.directory.DirectoryPlayer;
import otto.directory.PlayerDirectory;
import otto.directory.PlayerDirectoryStore;
import otto.directory.PlayerHealth;
import otto.league.LeagueWeek;
import otto.nflverse.NflverseStore;
import otto.nflverse.PlayerIdMap;
import otto.nflverse.Schedule;
import otto.nflverse.Transactions;
import otto.nflverse.Transactions.Kind;
import otto.nflverse.Transactions.Move;
import otto.nflverse.WeeklyStats;
import otto.sleeper.LeagueRules;
import otto.snapshot.RosterSnapshot;
import otto.storage.JsonStore;

/**
 * Finds the NFL trades and injured-reserve moves that change what the user
 * should do with his team. A trade counts when it moved a running back,
 * receiver or tight end on his roster. An injured-reserve move counts once
 * that player's team has played without him and a free agent took enough of
 * his work to be worth adding.
 *
 * <p>The moves are worked out at most once per {@link #SCAN_INTERVAL},
 * because the files behind them are large and change a few times a day.
 */
@Component
public class RosterMoves {

    static final Duration SCAN_INTERVAL = Duration.ofHours(1);

    private static final Logger log = LoggerFactory.getLogger(RosterMoves.class);

    private static final String DOCUMENT = "roster-moves";
    private static final ZoneId EASTERN = ZoneId.of("America/New_York");
    private static final String RUNNING_BACK = "RB";

    private static final int TRADE_NEWS_DAYS = 14;

    private static final int INJURY_NEWS_DAYS = 14;

    /** A player on injured reserve misses at least this many games. */
    private static final int FEWEST_GAMES_MISSED = 4;

    /** The targets and carries in one game that make a backfill worth adding. */
    private static final double PICKUP_WORK_BACK = 10;
    private static final double PICKUP_WORK_RECEIVER = 6;

    /** A teammate with at least this share of the busiest one's work split it with him. */
    private static final double SPLIT_SHARE = 0.75;

    private final NflverseStore nflverse;
    private final PlayerDirectoryStore directory;
    private final JsonStore store;

    public RosterMoves(NflverseStore nflverse, PlayerDirectoryStore directory, JsonStore store) {
        this.nflverse = nflverse;
        this.directory = directory;
        this.store = store;
    }

    private record Scan(Instant at, List<RosterMove> moves) {
    }

    private record Sources(Transactions transactions, WeeklyStats stats, Schedule schedule,
            PlayerIdMap ids, Map<String, DirectoryPlayer> players) {
    }

    private record Subject(String playerId, String name, String position, Move move) {

        String key(String kind) {
            return "roster-move:%s:%s:%s".formatted(kind, playerId, move.date());
        }
    }

    /**
     * Returns the moves that matter to the user's team now, leaving out one
     * whose player has left the roster or whose free agent has been taken.
     *
     * <p>Side effects: once per {@link #SCAN_INTERVAL}, reads the stored
     * nflverse files and writes what it found. When the files can't be
     * read, it returns nothing and the next call tries again.
     */
    public List<RosterMove> affecting(LeagueWeek league, RosterSnapshot roster, Instant now) {
        Set<String> rostered = rostered(league);
        return scanned(league, roster, now).stream()
                .filter(move -> roster.players().contains(move.playerId()))
                .filter(move -> move.pickupId() == null || !rostered.contains(move.pickupId()))
                .toList();
    }

    /**
     * Describes what the latest NFL trade of a player this season did to
     * his work and points, as Telegram HTML. Reads the stored nflverse files.
     *
     * @param week says how the user's league scores his games
     * @return empty when he hasn't been traded this season, or the stored
     *         files are missing
     */
    public Optional<String> tradeEffect(DirectoryPlayer player, WeekFacts week) {
        return sources().flatMap(sources -> sources.ids().gsisFor(player.playerId())
                .flatMap(gsisId -> latest(sources, gsisId, Kind.TRADED))
                .map(move -> MoveWording.tradeEffect(effect(player.fullName(),
                        player.position(), move, sources, week))));
    }

    private List<RosterMove> scanned(LeagueWeek league, RosterSnapshot roster, Instant now) {
        try {
            Optional<Scan> held = store.read(DOCUMENT, Scan.class);
            if (held.isPresent() && Duration.between(held.get().at(), now)
                    .compareTo(SCAN_INTERVAL) < 0) {
                return held.get().moves();
            }
            List<RosterMove> moves = sources()
                    .map(sources -> scan(sources, league, roster, now))
                    .orElse(List.of());
            store.write(DOCUMENT, new Scan(now, moves));
            return moves;
        } catch (RuntimeException e) {
            log.error("Cannot work out which NFL roster moves affect the user's team", e);
            return List.of();
        }
    }

    private Optional<Sources> sources() {
        Optional<Transactions> transactions = nflverse.transactions();
        Optional<WeeklyStats> stats = nflverse.weeklyStats()
                .filter(held -> !held.priorSeasonFinal());
        Optional<Schedule> schedule = nflverse.schedule();
        Optional<PlayerIdMap> ids = nflverse.playerIds();
        Optional<PlayerDirectory> players = directory.read();
        if (transactions.isEmpty() || stats.isEmpty() || schedule.isEmpty() || ids.isEmpty()
                || players.isEmpty()
                || !transactions.get().season().equals(stats.get().season())) {
            return Optional.empty();
        }
        return Optional.of(new Sources(transactions.get(), stats.get(), schedule.get(), ids.get(),
                players.get().players()));
    }

    private static List<RosterMove> scan(Sources sources, LeagueWeek league, RosterSnapshot roster,
            Instant now) {
        if (fantasySeasonOver(league)) {
            return List.of();
        }
        LocalDate today = now.atZone(EASTERN).toLocalDate();
        List<RosterMove> moves = new ArrayList<>();
        for (String playerId : roster.players()) {
            String position = roster.playerPositions().getOrDefault(playerId, "");
            Optional<String> gsisId = sources.ids().gsisFor(playerId);
            if (gsisId.isEmpty() || !Workload.COUNTED.contains(position)) {
                continue;
            }
            String name = roster.playerNames().getOrDefault(playerId, playerId);
            latest(sources, gsisId.get(), Kind.TRADED)
                    .map(move -> new Subject(playerId, name, position, move))
                    .flatMap(subject -> traded(subject, sources, league, roster, today))
                    .ifPresent(moves::add);
            latest(sources, gsisId.get(), Kind.INJURED_RESERVE)
                    .filter(move -> !move.date().isBefore(today.minusDays(INJURY_NEWS_DAYS)))
                    .map(move -> new Subject(playerId, name, position, move))
                    .flatMap(subject -> backfilled(subject, sources, league, roster, now))
                    .ifPresent(moves::add);
        }
        return List.copyOf(moves);
    }

    private static boolean fantasySeasonOver(LeagueWeek league) {
        return league.week().weekNumber().isPresent() && league.lastPlayoffWeek().isPresent()
                && league.week().weekNumber().getAsInt() > league.lastPlayoffWeek().getAsInt();
    }

    private static Optional<Move> latest(Sources sources, String gsisId, Kind kind) {
        return sources.transactions().rows().stream()
                .filter(move -> move.kind() == kind && move.gsisId().equals(gsisId))
                .max(Comparator.comparing(Move::date));
    }

    private static Optional<RosterMove> traded(Subject subject, Sources sources,
            LeagueWeek league, RosterSnapshot roster, LocalDate today) {
        Move move = subject.move();
        String playerId = subject.playerId();
        if (!move.to().equals(roster.playerTeams().get(playerId))
                || !league.week().canPlay(roster, playerId)
                || roster.reserve().contains(playerId) || roster.taxi().contains(playerId)) {
            return Optional.empty();
        }
        TradeEffect trade = effect(subject.name(), subject.position(), move, sources,
                league.week());
        boolean starting = roster.starters().contains(playerId);
        if (trade.after().count() == 0) {
            return move.date().isBefore(today.minusDays(TRADE_NEWS_DAYS)) ? Optional.empty()
                    : Optional.of(message(subject, "traded",
                            MoveWording.justTraded(trade, starting, trade.comparable())));
        }
        Optional<RosterMove> firstGame = trade.firstGameVerdict()
                .map(verdict -> message(subject, "first-game",
                        MoveWording.firstGame(trade, starting, verdict)));
        return firstGame.isPresent() || !trade.newsworthyChange() ? firstGame
                : Optional.of(message(subject, "settled", MoveWording.settled(trade, starting)));
    }

    private static TradeEffect effect(String name, String position, Move move, Sources sources,
            WeekFacts week) {
        return new TradeEffect(name, move.from(), move.to(),
                Workload.of(sources.stats(), move.gsisId(), move.from(), position, week.scoring()),
                Workload.of(sources.stats(), move.gsisId(), move.to(), position, week.scoring()));
    }

    private static RosterMove message(Subject subject, String kind, MoveWording.Text text) {
        return new RosterMove(subject.key(kind), subject.playerId(), subject.name(),
                subject.move().to(), null, text.message(), text.why());
    }

    private static Optional<RosterMove> backfilled(Subject subject, Sources sources,
            LeagueWeek league, RosterSnapshot roster, Instant now) {
        String team = subject.move().to();
        PlayerHealth health = roster.playerHealth().getOrDefault(subject.playerId(),
                PlayerHealth.ACTIVE);
        List<Schedule.Game> left = gamesFrom(sources, team, subject.move().date());
        Optional<Schedule.Game> latest = left.stream().filter(Schedule.Game::finished)
                .max(Comparator.comparingInt(Schedule.Game::week));
        if (!health.rulesOutPlaying() || latest.isEmpty()) {
            return Optional.empty();
        }
        List<Contender> contenders = contenders(subject, sources, latest.get().week(), league);
        if (contenders.stream().anyMatch(
                each -> roster.players().contains(each.player().playerId()))) {
            return Optional.empty();
        }
        Set<String> rostered = rostered(league);
        return contenders.stream()
                .filter(each -> !rostered.contains(each.player().playerId()))
                .max(Comparator.comparingDouble(each -> each.line().points()))
                .flatMap(best -> pickup(subject, best, contenders, league, roster, now,
                        new Absence(latest.get().week(), left.size() <= FEWEST_GAMES_MISSED)));
    }

    private record Absence(int latestWeekWithoutHim, boolean seasonOver) {
    }

    private static List<Schedule.Game> gamesFrom(Sources sources, String team, LocalDate day) {
        return sources.schedule().rows().stream()
                .filter(game -> game.season().equals(sources.stats().season()))
                .filter(game -> game.home().equals(team) || game.away().equals(team))
                .filter(game -> !game.kickoff().atZone(EASTERN).toLocalDate().isBefore(day))
                .toList();
    }

    private record Contender(DirectoryPlayer player, Workload.Line line) {
    }

    private static List<Contender> contenders(Subject subject, Sources sources, int week,
            LeagueWeek league) {
        String position = subject.position();
        List<Contender> teammates = sources.stats().rows().stream()
                .filter(row -> row.week() == week && row.team().equals(subject.move().to())
                        && row.position().equals(position)
                        && !row.gsisId().equals(subject.move().gsisId()))
                .flatMap(row -> sources.ids().sleeperForGsis(row.gsisId())
                        .map(sources.players()::get)
                        .map(player -> new Contender(player,
                                Workload.line(row, league.week().scoring())))
                        .stream())
                .toList();
        double most = teammates.stream().mapToDouble(each -> each.line().work()).max().orElse(0);
        double enough = Math.max(most * SPLIT_SHARE,
                RUNNING_BACK.equals(position) ? PICKUP_WORK_BACK : PICKUP_WORK_RECEIVER);
        return teammates.stream().filter(each -> each.line().work() >= enough).toList();
    }

    private static Optional<RosterMove> pickup(Subject subject, Contender best,
            List<Contender> contenders, LeagueWeek league, RosterSnapshot roster, Instant now,
            Absence absence) {
        String playerId = subject.playerId();
        Pickups.Choice choice = Pickups.choose(roster, league.week(),
                new Pickups.Subject(playerId, true), List.of(best.player()), Set.of());
        if (choice.playerId().isEmpty()) {
            return Optional.empty();
        }
        Backfill backfill = new Backfill(subject.name(), subject.move().to(),
                absence.seasonOver(), RUNNING_BACK.equals(subject.position()), teammate(best),
                contenders.stream().filter(each -> each != best)
                        .max(Comparator.comparingDouble(each -> each.line().work()))
                        .map(RosterMoves::teammate),
                absence.latestWeekWithoutHim(),
                league.week().weekNumber().orElse(0) == absence.latestWeekWithoutHim() + 1);
        MoveWording.Text text = MoveWording.pickup(backfill,
                room(subject, choice, absence.seasonOver(), league, roster, now));
        return Optional.of(new RosterMove(subject.key("backfill"), playerId, subject.name(),
                subject.move().to(), best.player().playerId(), text.message(), text.why()));
    }

    private static Backfill.Teammate teammate(Contender contender) {
        return new Backfill.Teammate(contender.player().fullName(), contender.line());
    }

    private static MoveWording.Room room(Subject subject, Pickups.Choice choice,
            boolean seasonOver, LeagueWeek league, RosterSnapshot roster, Instant now) {
        if (league.league().activeRosterSpots() > roster.activePlayerCount()) {
            return MoveWording.Room.OPEN_SPOT;
        }
        String playerId = subject.playerId();
        boolean irOpen = RosterPlans.forStatusChange(league.league(), roster, league.week(), now,
                        new RosterPlans.DecisionSubject(playerId,
                                roster.playerHealth().get(playerId), true, choice,
                                Optional.empty()),
                        id -> roster.playerNames().getOrDefault(id, id))
                .legal().stream().anyMatch(plan -> plan.id().equals(RosterPlans.MOVE_TO_IR_ADD));
        if (irOpen) {
            return MoveWording.Room.HURT_PLAYER_TO_IR;
        }
        boolean redraft = league.league().rules().format()
                .filter(LeagueRules.LeagueFormat.REDRAFT::equals).isPresent();
        return redraft && seasonOver && !roster.reserve().contains(playerId)
                ? MoveWording.Room.DROP_HURT_PLAYER : MoveWording.Room.DROP_SOMEONE;
    }

    private static Set<String> rostered(LeagueWeek league) {
        Set<String> rostered = new HashSet<>();
        league.rosters().forEach(team -> rostered.addAll(team.players()));
        return rostered;
    }
}
