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
import java.util.OptionalDouble;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.stream.DoubleStream;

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
import otto.lineup.LineupOptimizer;
import otto.lineup.LineupSwap;
import otto.nflverse.NflverseStore;
import otto.nflverse.PlayerIdMap;
import otto.nflverse.Schedule;
import otto.nflverse.Transactions;
import otto.nflverse.Transactions.Kind;
import otto.nflverse.Transactions.Move;
import otto.nflverse.WeeklyStats;
import otto.settings.SettingsStore;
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
 * <p>Neither is worth a message unless it improves the user's team this week:
 * a trade has to change who starts, and a free agent has to start or beat the
 * weakest player on the bench by the user's bench-swap margin.
 *
 * <p>The files are read at most once per {@link #SCAN_INTERVAL},
 * because they are large and change a few times a day. The user's lineup and
 * bench are weighed on every call, so advice never rests on an old roster.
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
    private final LineupOptimizer optimizer;
    private final SettingsStore settings;

    public RosterMoves(NflverseStore nflverse, PlayerDirectoryStore directory, JsonStore store,
            LineupOptimizer optimizer, SettingsStore settings) {
        this.nflverse = nflverse;
        this.directory = directory;
        this.store = store;
        this.optimizer = optimizer;
        this.settings = settings;
    }

    private record Findings(Instant at, List<Trade> trades, List<Injury> injuries) {
    }

    private record Trade(String playerId, LocalDate date, TradeEffect effect) {
    }

    private record Injury(String playerId, String name, String position, LocalDate date,
            String team, int latestWeek, boolean outForSeason, List<Contender> contenders,
            double teammatesWork) {
    }

    private record Contender(DirectoryPlayer player, Workload.Line line) {
    }

    private record Sources(Transactions transactions, WeeklyStats stats, Schedule schedule,
            PlayerIdMap ids, Map<String, DirectoryPlayer> players) {
    }

    /**
     * Returns the moves that matter to the user's team now, weighed against
     * his current lineup and bench.
     *
     * <p>Side effects: once per {@link #SCAN_INTERVAL}, reads the stored
     * nflverse files and writes what they say about his players. When the
     * files are missing or can't be read, it returns nothing and the next
     * call tries again.
     */
    public List<RosterMove> affecting(LeagueWeek league, RosterSnapshot roster, Instant now) {
        try {
            return fantasySeasonOver(league) ? List.of()
                    : weighed(findings(league, roster, now), league, roster, now);
        } catch (RuntimeException e) {
            log.error("Cannot work out which NFL roster moves affect the user's team", e);
            return List.of();
        }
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

    private List<RosterMove> weighed(Findings findings, LeagueWeek league, RosterSnapshot roster,
            Instant now) {
        LineupImpact impact = new LineupImpact(optimizer, roster, league.week(), now);
        double margin = settings.edgeThreshold();
        List<RosterMove> moves = new ArrayList<>();
        Set<String> taken = new HashSet<>();
        for (Trade trade : findings.trades()) {
            traded(trade, league, roster, now, impact, margin, taken).ifPresent(move -> {
                moves.add(move);
                taken.add(move.swap().starting());
            });
        }
        for (Injury injury : findings.injuries()) {
            backfilled(injury, league, roster, now, impact, margin)
                    .filter(move -> taken.add(move.pickupId()))
                    .ifPresent(moves::add);
        }
        return List.copyOf(moves);
    }

    private Findings findings(LeagueWeek league, RosterSnapshot roster, Instant now) {
        Optional<Findings> held = store.read(DOCUMENT, Findings.class);
        if (held.isPresent()
                && Duration.between(held.get().at(), now).compareTo(SCAN_INTERVAL) < 0) {
            return held.get();
        }
        Optional<Findings> found = sources().map(sources -> scan(sources, league, roster, now));
        found.ifPresent(findings -> store.write(DOCUMENT, findings));
        return found.orElse(new Findings(now, List.of(), List.of()));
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

    private static Findings scan(Sources sources, LeagueWeek league, RosterSnapshot roster,
            Instant now) {
        LocalDate today = now.atZone(EASTERN).toLocalDate();
        List<Trade> trades = new ArrayList<>();
        List<Injury> injuries = new ArrayList<>();
        for (String playerId : roster.players()) {
            String position = roster.playerPositions().getOrDefault(playerId, "");
            Optional<String> gsisId = sources.ids().gsisFor(playerId);
            if (gsisId.isEmpty() || !Workload.COUNTED.contains(position)) {
                continue;
            }
            latest(sources, gsisId.get(), Kind.TRADED)
                    .map(move -> new Trade(playerId, move.date(), effect(name(roster, playerId),
                            position, move, sources, league.week())))
                    .ifPresent(trades::add);
            latest(sources, gsisId.get(), Kind.INJURED_RESERVE)
                    .filter(move -> !move.date().isBefore(today.minusDays(INJURY_NEWS_DAYS)))
                    .flatMap(move -> injury(playerId, name(roster, playerId), position, move,
                            sources, league.week()))
                    .ifPresent(injuries::add);
        }
        return new Findings(now, List.copyOf(trades), List.copyOf(injuries));
    }

    private static String key(String kind, String playerId, LocalDate date) {
        return "roster-move:%s:%s:%s".formatted(kind, playerId, date);
    }

    private static boolean fantasySeasonOver(LeagueWeek league) {
        return league.week().weekNumber().isPresent() && league.lastPlayoffWeek().isPresent()
                && league.week().weekNumber().getAsInt() > league.lastPlayoffWeek().getAsInt();
    }

    private static Optional<Move> latest(Sources sources, String gsisId, Kind kind) {
        return sources.transactions().rows().stream()
                .filter(move -> move.kind() == kind && move.gsisId().equals(gsisId))
                .reduce((held, next) -> next.date().isBefore(held.date())
                        || next.date().equals(held.date()) && next.to().equals(held.from())
                                ? held : next);
    }

    private static Optional<RosterMove> traded(Trade news, LeagueWeek league,
            RosterSnapshot roster, Instant now, LineupImpact impact, double margin,
            Set<String> taken) {
        TradeEffect trade = news.effect();
        String playerId = news.playerId();
        if (!roster.players().contains(playerId)
                || !trade.to().equals(roster.playerTeams().get(playerId))
                || impact.points(playerId).isEmpty()) {
            return Optional.empty();
        }
        if (trade.after().count() == 0) {
            boolean old = news.date().isBefore(
                    now.atZone(EASTERN).toLocalDate().minusDays(TRADE_NEWS_DAYS));
            return old || !roster.starters().contains(playerId) ? Optional.empty()
                    : impact.sitting(playerId, taken).map(swap -> message(news, "traded", swap,
                            MoveWording.justTraded(trade, wording(swap, roster, impact))));
        }
        if (trade.firstGameVerdict().isPresent()) {
            TradeEffect.FirstGame verdict = trade.firstGameVerdict().get();
            return swapMatchingForm(playerId, verdict.good(), roster, impact, margin, taken)
                    .map(swap -> message(news, "first-game", swap, MoveWording.firstGame(trade,
                            verdict, wording(swap, roster, impact))));
        }
        return trade.newsworthyChange()
                ? swapMatchingForm(playerId, trade.helped(), roster, impact,
                        margin, taken)
                        .map(swap -> message(news, "settled", swap,
                                MoveWording.settled(trade, wording(swap, roster, impact))))
                : Optional.empty();
    }

    private static Optional<LineupSwap> swapMatchingForm(String playerId, boolean doingWell,
            RosterSnapshot roster, LineupImpact impact, double margin, Set<String> taken) {
        if (roster.starters().contains(playerId)) {
            return doingWell ? Optional.empty() : impact.sitting(playerId, taken);
        }
        return doingWell ? impact.starting(playerId).filter(swap -> swap.gain() >= margin)
                : Optional.empty();
    }

    private static MoveWording.Swap wording(LineupSwap swap, RosterSnapshot roster,
            LineupImpact impact) {
        return new MoveWording.Swap(name(roster, swap.starting()),
                impact.points(swap.starting()).orElseThrow(), name(roster, swap.sitting()),
                impact.points(swap.sitting()).orElseThrow());
    }

    private static String name(RosterSnapshot roster, String playerId) {
        return roster.playerNames().getOrDefault(playerId, playerId);
    }

    private static TradeEffect effect(String name, String position, Move move, Sources sources,
            WeekFacts week) {
        int leftBefore = firstWeek(gamesFrom(sources, move.from(), move.date()));
        int joinedFrom = firstWeek(gamesFrom(sources, move.to(), move.date()));
        return new TradeEffect(name, move.from(), move.to(),
                Workload.of(sources.stats(), move.gsisId(), move.from(),
                        played -> played < leftBefore, position, week.scoring()),
                Workload.of(sources.stats(), move.gsisId(), move.to(),
                        played -> played >= joinedFrom, position, week.scoring()));
    }

    private static RosterMove message(Trade news, String kind, LineupSwap swap,
            MoveWording.Text text) {
        return new RosterMove(key(kind, news.playerId(), news.date()), news.playerId(),
                news.effect().player(), news.effect().to(), null, swap, text.message(),
                text.why());
    }

    private static List<Schedule.Game> gamesFrom(Sources sources, String team, LocalDate day) {
        return sources.schedule().rows().stream()
                .filter(game -> game.season().equals(sources.stats().season()))
                .filter(game -> game.home().equals(team) || game.away().equals(team))
                .filter(game -> !game.kickoff().atZone(EASTERN).toLocalDate().isBefore(day))
                .toList();
    }

    private static int firstWeek(List<Schedule.Game> games) {
        return games.stream().mapToInt(Schedule.Game::week).min().orElse(Integer.MAX_VALUE);
    }

    private static Optional<Injury> injury(String playerId, String name, String position,
            Move move, Sources sources, WeekFacts week) {
        String team = move.to();
        List<Schedule.Game> left = gamesFrom(sources, team, move.date());
        int firstWeekOut = firstWeek(left);
        Optional<Schedule.Game> latest = left.stream().filter(Schedule.Game::finished)
                .max(Comparator.comparingInt(Schedule.Game::week));
        double enough = RUNNING_BACK.equals(position) ? PICKUP_WORK_BACK : PICKUP_WORK_RECEIVER;
        IntPredicate beforeHeWasHurt = played -> played < firstWeekOut;
        if (latest.isEmpty() || Workload.of(sources.stats(), move.gsisId(), team,
                beforeHeWasHurt, position, week.scoring()).perGame().work() < enough) {
            return Optional.empty();
        }
        List<WeeklyStats.StatLine> teammates = sources.stats().rows().stream()
                .filter(row -> row.week() == latest.get().week() && row.team().equals(team)
                        && row.position().equals(position)
                        && !row.gsisId().equals(move.gsisId()))
                .toList();
        double most = work(teammates, week).max().orElse(0);
        List<Contender> contenders = teammates.stream()
                .filter(row -> Workload.line(row, week.scoring()).work()
                        >= Math.max(most * SPLIT_SHARE, enough))
                .filter(row -> Workload.line(row, week.scoring()).work()
                        > Workload.of(sources.stats(), row.gsisId(), team, beforeHeWasHurt,
                                position, week.scoring()).perGame().work())
                .flatMap(row -> sources.ids().sleeperForGsis(row.gsisId())
                        .map(sources.players()::get)
                        .map(player -> new Contender(player,
                                Workload.line(row, week.scoring())))
                        .stream())
                .toList();
        return Optional.of(new Injury(playerId, name, position, move.date(), team,
                latest.get().week(), left.size() <= FEWEST_GAMES_MISSED, contenders,
                work(teammates, week).sum()));
    }

    private static DoubleStream work(List<WeeklyStats.StatLine> rows, WeekFacts week) {
        return rows.stream().mapToDouble(row -> Workload.line(row, week.scoring()).work());
    }

    private static Optional<RosterMove> backfilled(Injury injury, LeagueWeek league,
            RosterSnapshot roster, Instant now, LineupImpact impact, double margin) {
        PlayerHealth health = roster.playerHealth().getOrDefault(injury.playerId(),
                PlayerHealth.ACTIVE);
        if (!roster.players().contains(injury.playerId()) || !health.rulesOutPlaying()
                || injury.contenders().stream().anyMatch(
                        each -> roster.players().contains(each.player().playerId()))) {
            return Optional.empty();
        }
        Set<String> rostered = rostered(league);
        return injury.contenders().stream()
                .filter(each -> !rostered.contains(each.player().playerId()))
                .sorted(Comparator.comparingDouble((Contender each) -> each.line().points())
                        .reversed())
                .flatMap(each -> pickup(injury, each, league, roster, now, impact, margin)
                        .stream())
                .findFirst();
    }

    private static Optional<RosterMove> pickup(Injury injury, Contender best, LeagueWeek league,
            RosterSnapshot roster, Instant now, LineupImpact impact, double margin) {
        String playerId = injury.playerId();
        OptionalDouble projected = impact.projection(best.player());
        boolean starts = impact.gainFrom(best.player()) >= margin;
        Optional<Backfill.BenchPlayer> beats = starts ? Optional.empty()
                : impact.weakestBench(playerId)
                        .map(bench -> new Backfill.BenchPlayer(name(roster, bench),
                                impact.points(bench).orElseThrow()))
                        .filter(bench -> projected.orElse(0) - bench.projected() >= margin);
        if (projected.isEmpty() || !starts && beats.isEmpty()) {
            return Optional.empty();
        }
        Pickups.Choice choice = Pickups.choose(roster, league.week(),
                new Pickups.Subject(playerId, true), List.of(best.player()), Set.of());
        if (choice.playerId().isEmpty()) {
            return Optional.empty();
        }
        Backfill backfill = new Backfill(injury.name(), injury.team(), injury.outForSeason(),
                injury.position(), teammate(best),
                injury.contenders().stream()
                        .filter(each -> !each.player().playerId().equals(
                                best.player().playerId()))
                        .max(Comparator.comparingDouble(each -> each.line().work()))
                        .map(RosterMoves::teammate),
                best.line().work() * 2 > injury.teammatesWork(), injury.latestWeek(),
                league.week().weekNumber().orElse(0) == injury.latestWeek() + 1,
                projected.getAsDouble(), beats);
        MoveWording.Text text = MoveWording.pickup(backfill,
                room(playerId, choice, injury.outForSeason(), league, roster, now));
        return Optional.of(new RosterMove(key("backfill", playerId, injury.date()), playerId,
                injury.name(), injury.team(), best.player().playerId(), null, text.message(),
                text.why()));
    }

    private static Backfill.Teammate teammate(Contender contender) {
        return new Backfill.Teammate(contender.player().fullName(), contender.line());
    }

    private static MoveWording.Room room(String playerId, Pickups.Choice choice,
            boolean outForSeason, LeagueWeek league, RosterSnapshot roster, Instant now) {
        if (league.league().activeRosterSpots() > roster.activePlayerCount()) {
            return MoveWording.Room.OPEN_SPOT;
        }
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
        return redraft && outForSeason && !roster.reserve().contains(playerId)
                ? MoveWording.Room.DROP_HURT_PLAYER : MoveWording.Room.DROP_SOMEONE;
    }

    private static Set<String> rostered(LeagueWeek league) {
        Set<String> rostered = new HashSet<>();
        league.rosters().forEach(team -> rostered.addAll(team.players()));
        return rostered;
    }
}
