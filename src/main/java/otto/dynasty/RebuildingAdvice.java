package otto.dynasty;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import otto.directory.DirectoryPlayer;
import otto.directory.PlayerHealth;
import otto.league.LeagueWeek;
import otto.market.DraftPick;
import otto.market.MarketPlayer;
import otto.market.MarketQuote;
import otto.market.MarketValuation;
import otto.nflverse.NflverseStore;
import otto.nflverse.WeeklyStats;
import otto.snapshot.RosterSnapshot;
import otto.sleeper.SourceResult;
import otto.team.Direction;
import otto.team.LeagueDirections;
import otto.team.TeamDirection;
import otto.team.TeamDirections;
import otto.trade.LeaguePicks;
import otto.trade.TradeWindows;

/**
 * Tells a dynasty user who is rebuilding what to do about a good player
 * who is out for the season.
 */
@Component
public class RebuildingAdvice {

    /** How many times his trade value a really great offer pays. */
    private static final double GREAT_OFFER_MULTIPLE = 1.15;

    /** How far a fair price may sit from his trade value. */
    private static final double MAX_FAIR_PRICE_GAP = 0.10;

    /** The least a player the user offers may be worth against him. */
    private static final double MIN_OFFER_SHARE = 0.75;

    /** From this age a healthy player helps a contender more than a rebuilding team. */
    private static final double MIN_WIN_NOW_AGE = 26;

    private final ContractOutlooks outlooks;
    private final TeamDirections directions;
    private final MarketValuation valuation;
    private final LeaguePicks picks;
    private final TradeWindows tradeWindows;
    private final NflverseStore nflverse;
    private final Clock clock;

    RebuildingAdvice(ContractOutlooks outlooks, TeamDirections directions,
            MarketValuation valuation, LeaguePicks picks, TradeWindows tradeWindows,
            NflverseStore nflverse, Clock clock) {
        this.outlooks = outlooks;
        this.directions = directions;
        this.valuation = valuation;
        this.picks = picks;
        this.tradeWindows = tradeWindows;
        this.nflverse = nflverse;
        this.clock = clock;
    }

    /**
     * Returns the advice, or empty when this isn't the case to judge: the
     * league isn't dynasty, the user hasn't said he is rebuilding, nobody
     * holds the player, or he isn't a top back or receiver losing most of
     * a year to injury. It is also empty when his value, age, games or
     * contract can't be read, and when the news says he might not play next
     * season.
     *
     * <p>Side effects: one Sleeper news request and a research cache write
     * when the feed held something new; and those of {@link TeamDirections#read},
     * {@link MarketValuation#rostered} and {@link LeaguePicks#priced}.
     */
    public Optional<DynastyNote> about(DirectoryPlayer player, LeagueWeek league) {
        Instant now = clock.instant();
        Optional<RosterSnapshot> holder = league.rosters().stream()
                .filter(team -> team.holds(player.playerId())).findFirst();
        if (!league.league().rules().dynasty() || !player.health().rulesOutPlaying()
                || holder.isEmpty() || league.userRoster().isEmpty()
                || !(directions.read(league, now)
                        instanceof SourceResult.Ok<LeagueDirections>(LeagueDirections teams, _))
                || teams.user().filter(user -> user.direction() == Direction.REBUILDING)
                        .isEmpty()
                || !(valuation.rostered(league.league(), league.rosters(), now)
                        instanceof SourceResult.Ok<MarketValuation.LeagueValues>(
                                MarketValuation.LeagueValues market, _))) {
            return Optional.empty();
        }
        return hurt(player, league, market, now).map(hurt -> {
            boolean closed = tradeWindows.read(league).closed();
            if (holder.get().userRoster()) {
                return RebuildingWording.holding(hurt, greatOffer(hurt, league, now), closed);
            }
            String manager = holder.get().manager();
            if (!hurt.young()) {
                return RebuildingWording.tooOld(hurt);
            }
            Direction theirs = teams.teams().stream()
                    .filter(team -> team.rosterId() == holder.get().rosterId())
                    .map(TeamDirection::direction).findFirst().orElse(Direction.MIDDLE);
            boolean rebuilding = theirs == Direction.REBUILDING;
            return rebuilding || league.playoffsOver()
                    ? RebuildingWording.noDiscount(hurt, manager, rebuilding,
                            fairPrice(hurt, league, now), closed)
                    : RebuildingWording.buy(hurt, manager,
                            theirs == Direction.CONTENDING && !league.regularSeasonOver(),
                            offer(hurt, league, market), closed);
        });
    }

    private Optional<HurtPlayer> hurt(DirectoryPlayer player, LeagueWeek league,
            MarketValuation.LeagueValues market, Instant now) {
        Integer value = market.values().get(player.playerId());
        Double age = market.ages().get(player.playerId());
        if (value == null || age == null
                || !HurtPlayer.worthWaitingFor(player.position(),
                        rank(player, league, market, now))) {
            return Optional.empty();
        }
        OptionalInt lastWeek = lastWeek(player);
        return outlooks.read(player).filter(outlook -> !outlook.news().inDoubt())
                .filter(_ -> lastWeek.isPresent())
                .flatMap(outlook -> outlook.seasonInjury().map(injury -> new HurtPlayer(outlook,
                        injury, age.intValue(), value, lastWeek.getAsInt())))
                .filter(HurtPlayer::longAbsence);
    }

    /** Returns his place among everyone at his position, or among the rostered without a list. */
    private int rank(DirectoryPlayer player, LeagueWeek league,
            MarketValuation.LeagueValues market, Instant now) {
        MarketValuation.Subject him = new MarketValuation.Subject.Player(player.playerId(),
                player.fullName());
        if (valuation.quote(league.league(), league.rosters(), him, now)
                        instanceof SourceResult.Ok<MarketQuote>(MarketQuote quote, _)
                && quote.listing().flatMap(MarketPlayer::positionRank).isPresent()) {
            return quote.listing().flatMap(MarketPlayer::positionRank).get();
        }
        return rosteredRank(player, league, market);
    }

    private static int rosteredRank(DirectoryPlayer player, LeagueWeek league,
            MarketValuation.LeagueValues market) {
        int value = market.values().get(player.playerId());
        return 1 + (int) league.rosters().stream()
                .flatMap(team -> team.playerPositions().entrySet().stream())
                .filter(held -> held.getValue().equals(player.position()))
                .filter(held -> market.values().getOrDefault(held.getKey(), 0) > value)
                .count();
    }

    /** Returns 0 when he hasn't played, and empty when his games this season can't be read. */
    private OptionalInt lastWeek(DirectoryPlayer player) {
        Optional<String> gsisId = nflverse.playerIds()
                .flatMap(ids -> ids.gsisFor(player.playerId()));
        Optional<WeeklyStats> stats = nflverse.weeklyStats()
                .filter(season -> !season.priorSeasonFinal());
        return gsisId.isEmpty() || stats.isEmpty() ? OptionalInt.empty()
                : OptionalInt.of(stats.get().rows().stream()
                        .filter(line -> line.gsisId().equals(gsisId.get()))
                        .mapToInt(WeeklyStats.StatLine::week).max().orElse(0));
    }

    private Optional<DraftPick> greatOffer(HurtPlayer hurt, LeagueWeek league, Instant now) {
        int user = league.userRoster().orElseThrow().rosterId();
        return picks.priced(league, now).entrySet().stream()
                .filter(team -> team.getKey() != user)
                .flatMap(team -> team.getValue().stream())
                .filter(pick -> pick.value() >= hurt.value() * GREAT_OFFER_MULTIPLE)
                .min(Comparator.comparingInt(LeaguePicks.PricedPick::value))
                .map(LeaguePicks.PricedPick::pick);
    }

    /** Returns one of the user's own picks worth about as much as him, else two, else none. */
    private List<DraftPick> fairPrice(HurtPlayer hurt, LeagueWeek league, Instant now) {
        List<LeaguePicks.PricedPick> own = picks.priced(league, now).getOrDefault(
                league.userRoster().orElseThrow().rosterId(), List.of()).stream()
                .sorted(Comparator.comparingInt(LeaguePicks.PricedPick::value).reversed())
                .toList();
        Stream<List<LeaguePicks.PricedPick>> pairs = IntStream.range(0, own.size()).boxed()
                .flatMap(first -> IntStream.range(first + 1, own.size())
                        .mapToObj(second -> List.of(own.get(first), own.get(second))));
        return Stream.concat(own.stream().map(List::of), pairs)
                .filter(offer -> gap(offer, hurt) <= MAX_FAIR_PRICE_GAP)
                .min(Comparator.<List<LeaguePicks.PricedPick>>comparingInt(List::size)
                        .thenComparingDouble(offer -> gap(offer, hurt)))
                .orElse(List.of()).stream().map(LeaguePicks.PricedPick::pick).toList();
    }

    private static double gap(List<LeaguePicks.PricedPick> offer, HurtPlayer hurt) {
        int worth = offer.stream().mapToInt(LeaguePicks.PricedPick::value).sum();
        return Math.abs(worth - hurt.value()) / (double) hurt.value();
    }

    private static Optional<RebuildingWording.Offer> offer(HurtPlayer hurt, LeagueWeek league,
            MarketValuation.LeagueValues market) {
        RosterSnapshot user = league.userRoster().orElseThrow();
        return user.players().stream()
                .filter(id -> market.ages().getOrDefault(id, 0.0) >= MIN_WIN_NOW_AGE)
                .filter(id -> user.playerHealth().getOrDefault(id, PlayerHealth.UNKNOWN)
                        == PlayerHealth.ACTIVE)
                .filter(id -> user.playerNames().containsKey(id))
                .filter(id -> share(id, hurt, market) >= MIN_OFFER_SHARE
                        && share(id, hurt, market) <= 1)
                .max(Comparator.comparingDouble(id -> share(id, hurt, market)))
                .map(id -> new RebuildingWording.Offer(user.playerNames().get(id),
                        share(id, hurt, market)));
    }

    private static double share(String id, HurtPlayer hurt,
            MarketValuation.LeagueValues market) {
        return market.values().getOrDefault(id, 0) / (double) hurt.value();
    }
}
