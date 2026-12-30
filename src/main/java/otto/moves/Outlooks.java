package otto.moves;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import otto.events.EventLog;
import otto.league.LeagueWeek;
import otto.market.MarketQuote;
import otto.market.MarketValuation;
import otto.nflverse.ExpectedPoints;
import otto.nflverse.NflverseStore;
import otto.nflverse.PlayerIdMap;
import otto.nflverse.Players;
import otto.nflverse.Transactions;
import otto.nflverse.Transactions.Kind;
import otto.nflverse.Transactions.Move;
import otto.sleeper.LeagueRules;
import otto.sleeper.SourceResult;
import otto.snapshot.RosterSnapshot;

/**
 * Finds what an NFL signing or trade means for a player beyond this week,
 * in leagues where the user keeps players.
 *
 * <p>In a dynasty league, before the season's first game, it finds an aging
 * player whose team added someone nearly as busy at his position. In a keeper
 * league, in its last week, it finds a player who scores clearly more with
 * the team he joined this year and is worth more than keeping him costs.
 */
@Component
public class Outlooks {

    private static final Logger log = LoggerFactory.getLogger(Outlooks.class);

    private static final ZoneId EASTERN = ZoneId.of("America/New_York");
    private static final int NEWS_DAYS = 30;

    /** Sleeper counts preseason weeks from 1 too, so an early week alone doesn't mean games count. */
    private static final int PRESEASON_WEEKS = 4;
    private static final int FULL_SEASON_GAMES = 8;
    private static final String RUNNING_BACK = "RB";

    /** The age from which a player at each position tends to lose his trade value for good. */
    private static final Map<String, Integer> AGING = Map.of(RUNNING_BACK, 28, "WR", 30, "TE", 31);

    /** The new player has at least this share of his work. */
    private static final double AS_BUSY = 0.75;
    private static final double CLEARLY_MORE = 1.25;

    private final NflverseStore nflverse;
    private final MarketValuation market;
    private final EventLog eventLog;

    public Outlooks(NflverseStore nflverse, MarketValuation market, EventLog eventLog) {
        this.nflverse = nflverse;
        this.market = market;
        this.eventLog = eventLog;
    }

    /** A player's season with the last team he played for, in full PPR scoring. */
    record Season(String team, double workPerGame, double pointsPerGame) {
    }

    private record Joined(String playerId, String gsisId, String name, String position,
            String team, Move move) {
    }

    /**
     * Returns the outlooks worth a message now.
     *
     * <p>Side effects: in a keeper league's last week, prices each player
     * found through {@link MarketValuation#quote}, until his message is
     * sent. A failed read returns nothing, and the next call tries again.
     */
    public List<RosterMove> affecting(LeagueWeek league, RosterSnapshot roster, Instant now) {
        try {
            Optional<LeagueRules.LeagueFormat> format = league.league().rules().format();
            boolean due = format.filter(kind -> switch (kind) {
                case REDRAFT -> false;
                case DYNASTY -> league.week().weekNumber().orElse(0) <= PRESEASON_WEEKS;
                case KEEPER -> RosterMoves.finalWeek(league);
            }).isPresent();
            if (!due) {
                return List.of();
            }
            boolean dynasty = format.get() == LeagueRules.LeagueFormat.DYNASTY;
            Optional<ExpectedPoints> current = nflverse.expectedPoints()
                    .filter(feed -> !feed.priorSeasonFinal());
            if (dynasty == current.isPresent()) {
                return List.of();
            }
            Optional<ExpectedPoints> last = nflverse.expectedPointsLastSeason();
            Optional<Transactions> transactions = nflverse.transactions();
            Optional<PlayerIdMap> ids = nflverse.playerIds();
            if (last.isEmpty() || transactions.isEmpty() || ids.isEmpty()) {
                return List.of();
            }
            List<Move> arrivals = transactions.get().rows().stream()
                    .filter(move -> Set.of(Kind.SIGNED, Kind.TRADED).contains(move.kind()))
                    .toList();
            return dynasty ? crowded(roster, ids.get(), arrivals, last.get(), now)
                    : keepers(league, roster, ids.get(), arrivals, last.get(), current.get(), now);
        } catch (RuntimeException e) {
            log.error("Cannot work out what NFL moves mean for the user's next season", e);
            return List.of();
        }
    }

    private List<RosterMove> crowded(RosterSnapshot roster, PlayerIdMap ids, List<Move> all,
            ExpectedPoints last, Instant now) {
        Optional<Players> register = nflverse.players();
        if (register.isEmpty()) {
            return List.of();
        }
        LocalDate today = now.atZone(EASTERN).toLocalDate();
        List<Move> arrivals = all.stream()
                .filter(move -> !move.date().isBefore(today.minusDays(NEWS_DAYS)))
                .sorted(Comparator.comparing(Move::date))
                .toList();
        return roster.players().stream()
                .flatMap(playerId -> crowded(playerId, roster, ids, arrivals, last,
                        register.get(), today).stream())
                .toList();
    }

    private Optional<RosterMove> crowded(String playerId, RosterSnapshot roster,
            PlayerIdMap ids, List<Move> arrivals, ExpectedPoints last, Players register, LocalDate today) {
        String position = roster.playerPositions().getOrDefault(playerId, "");
        String team = roster.playerTeams().getOrDefault(playerId, "");
        Optional<String> gsisId = ids.gsisFor(playerId);
        if (!AGING.containsKey(position) || gsisId.isEmpty()) {
            return Optional.empty();
        }
        OptionalInt age = register.rows().stream()
                .filter(player -> gsisId.get().equals(player.gsisId()))
                .findFirst().map(player -> player.ageOn(today)).orElse(OptionalInt.empty());
        Optional<Season> his = season(last, gsisId.get(), position);
        if (age.isEmpty() || age.getAsInt() < AGING.get(position)
                || his.filter(season -> season.team().equals(team) && busy(season, position))
                        .isEmpty()) {
            return Optional.empty();
        }
        return arrivals.stream()
                .filter(move -> move.to().equals(team) && !move.gsisId().equals(gsisId.get()))
                .flatMap(move -> register.rows().stream()
                        .filter(player -> move.gsisId().equals(player.gsisId())
                                && position.equals(player.position()))
                        .flatMap(player -> season(last, move.gsisId(), position).stream()
                                .filter(season -> !season.team().equals(team)
                                        && busy(season, position)
                                        && season.workPerGame() >= his.get().workPerGame() * AS_BUSY)
                                .map(season -> outlook("crowded", playerId, name(roster, playerId),
                                        move, MoveWording.crowded(name(roster, playerId),
                                                age.getAsInt(), his.get(), player.name(), season,
                                                move, RUNNING_BACK.equals(position))))))
                .findFirst();
    }

    private List<RosterMove> keepers(LeagueWeek league, RosterSnapshot roster, PlayerIdMap ids,
            List<Move> arrivals, ExpectedPoints last, ExpectedPoints current, Instant now) {
        return roster.players().stream()
                .flatMap(playerId -> joined(playerId, roster, ids, arrivals).stream())
                .flatMap(joined -> improved(joined, last, current).stream())
                .filter(move -> !eventLog.contains("alert:" + move.key()))
                .filter(move -> worthKeeping(move, league, now))
                .toList();
    }

    private Optional<Joined> joined(String playerId, RosterSnapshot roster,
            PlayerIdMap ids, List<Move> arrivals) {
        String position = roster.playerPositions().getOrDefault(playerId, "");
        String team = roster.playerTeams().getOrDefault(playerId, "");
        return ids.gsisFor(playerId).filter(_ -> Workload.COUNTED.contains(position))
                .flatMap(gsisId -> arrivals.stream()
                        .filter(move -> move.gsisId().equals(gsisId) && move.to().equals(team))
                        .max(Comparator.comparing(Move::date))
                        .map(move -> new Joined(playerId, gsisId, name(roster, playerId), position,
                                team, move)));
    }

    private static Optional<RosterMove> improved(Joined joined, ExpectedPoints last,
            ExpectedPoints current) {
        Optional<Season> before = season(last, joined.gsisId(), joined.position())
                .filter(season -> !season.team().equals(joined.team()) && season.pointsPerGame() > 0);
        Optional<Season> after = season(current, joined.gsisId(), joined.position())
                .filter(season -> season.team().equals(joined.team())
                        && busy(season, joined.position()));
        return before.isPresent() && after.isPresent()
                && after.get().pointsPerGame() >= before.get().pointsPerGame() * CLEARLY_MORE
                ? Optional.of(outlook("keep", joined.playerId(), joined.name(), joined.move(),
                        MoveWording.keep(joined.name(), before.get(), after.get(), joined.move(),
                                RUNNING_BACK.equals(joined.position()))))
                : Optional.empty();
    }

    private boolean worthKeeping(RosterMove move, LeagueWeek league, Instant now) {
        return market.quote(league.league(), league.snapshot().rosters(),
                new MarketValuation.Subject.Player(move.playerId(), move.player()), now)
                instanceof SourceResult.Ok<MarketQuote> quoted
                && quoted.value().keeper().filter(MarketQuote.Keeper::likely).isPresent();
    }

    private static boolean busy(Season season, String position) {
        return season.workPerGame() >= (RUNNING_BACK.equals(position) ? Takeover.WORTH_ADDING_BACK
                : Takeover.WORTH_ADDING_RECEIVER);
    }

    /** Returns his full season with the last team he played for, empty when he played too little. */
    private static Optional<Season> season(ExpectedPoints feed, String gsisId, String position) {
        List<ExpectedPoints.Line> games = feed.rows().stream()
                .filter(line -> line.gsisId().equals(gsisId) && line.fantasyPoints() != null)
                .sorted(Comparator.comparingInt(ExpectedPoints.Line::week))
                .toList();
        if (games.isEmpty()) {
            return Optional.empty();
        }
        String team = games.getLast().team();
        List<ExpectedPoints.Line> there = games.stream()
                .filter(line -> line.team().equals(team)).toList();
        return there.size() < FULL_SEASON_GAMES ? Optional.empty()
                : Optional.of(new Season(team,
                        there.stream().mapToDouble(line -> orZero(line.targets())
                                + (RUNNING_BACK.equals(position) ? orZero(line.carries()) : 0))
                                .average().orElse(0),
                        there.stream().mapToDouble(ExpectedPoints.Line::fantasyPoints)
                                .average().orElse(0)));
    }

    private static double orZero(Double value) {
        return value == null ? 0 : value;
    }

    private static String name(RosterSnapshot roster, String playerId) {
        return roster.playerNames().getOrDefault(playerId, playerId);
    }

    private static RosterMove outlook(String kind, String playerId, String name, Move move,
            MoveWording.Text text) {
        return new RosterMove("roster-move:%s:%s:%d".formatted(kind, playerId,
                move.date().getYear()), playerId, name, "", null, null, null, null, null, text.message(), text.why());
    }
}
