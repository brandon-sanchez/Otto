package otto.draft;

import java.time.Clock;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import otto.directory.DirectoryPlayer;
import otto.directory.PlayerDirectory;
import otto.directory.PlayerDirectoryStore;
import otto.league.LeagueWeek;
import otto.lineup.LeagueScoring;
import otto.lineup.PlayerPositions;
import otto.market.MarketValuation;
import otto.nflverse.NflverseStore;
import otto.nflverse.PlayerIdMap;
import otto.nflverse.Players;
import otto.nflverse.WeeklyStats;
import otto.sleeper.SourceResult;
import otto.snapshot.LeagueStatus;
import otto.snapshot.RosterSnapshot;
import otto.trade.TradeWindows;

/**
 * Finds this season's rookies who are getting the ball more, at a position
 * the user is short at and on somebody else's team or nobody's.
 */
@Component
public class RisingRookies {

    private final NflverseStore nflverse;
    private final PlayerDirectoryStore directory;
    private final MarketValuation valuation;
    private final TradeWindows tradeWindows;
    private final Clock clock;

    RisingRookies(NflverseStore nflverse, PlayerDirectoryStore directory,
            MarketValuation valuation, TradeWindows tradeWindows, Clock clock) {
        this.nflverse = nflverse;
        this.directory = directory;
        this.valuation = valuation;
        this.tradeWindows = tradeWindows;
        this.clock = clock;
    }

    /**
     * One rookie on the way up.
     *
     * @param nflRound the round the NFL drafted him in, empty when he went
     *        undrafted or nflverse doesn't say
     */
    record Riser(DirectoryPlayer player, RoleGrowth growth, Optional<Integer> nflRound) {
    }

    /**
     * Names the one rookie most worth getting, or says why nobody is. In a
     * redraft league, one the user can't get anymore this season comes last,
     * and is only something for the next draft.
     *
     * <p>Side effects: at most one request a day to each source of trade
     * values.
     *
     * @return the answer, or unavailable when no team in the league is the
     *         user's
     */
    public SourceResult<DraftNote> best(LeagueWeek league) {
        Optional<RosterSnapshot> user = league.userRoster();
        if (user.isEmpty()) {
            return new SourceResult.Unavailable<>("league", "no team in this league is yours");
        }
        Optional<WeeklyStats> stats = nflverse.weeklyStats()
                .filter(stored -> !stored.priorSeasonFinal());
        int latest = stats.stream().flatMap(stored -> stored.rows().stream())
                .mapToInt(WeeklyStats.StatLine::week).max().orElse(0);
        if (latest < RoleGrowth.FIRST_WEEK) {
            return new SourceResult.Ok<>(RisingWording.tooFewGames(latest > 0));
        }
        Optional<PlayerIdMap> ids = nflverse.playerIds();
        if (ids.isEmpty()) {
            return new SourceResult.Ok<>(RisingWording.rookiesUnknown());
        }
        if (!(valuation.rostered(league.league(), league.rosters(), clock.instant())
                instanceof SourceResult.Ok<MarketValuation.LeagueValues>(
                        MarketValuation.LeagueValues values, _))) {
            return new SourceResult.Ok<>(RisingWording.needsUnknown());
        }
        List<String> shortAt = new RosterNeeds(league, values, user.get()).standings().stream()
                .filter(RosterNeeds.Standing::inBottomHalf)
                .map(standing -> standing.need().position()).toList();
        Set<String> his = rostered(Stream.of(user.get()));
        List<Riser> risers = risers(stats.get(), ids.get(), latest, league.week().scoring()).stream()
                .filter(riser -> !his.contains(riser.player().playerId()))
                .sorted(Comparator.comparingDouble(
                        (Riser riser) -> riser.growth().lately().points()).reversed())
                .toList();
        return new SourceResult.Ok<>(risers.stream()
                .filter(riser -> shortAt.contains(riser.player().position()))
                .min(Comparator.comparing((Riser riser) -> way(riser, league).onlyInNextDraft())
                        .thenComparingInt(riser -> shortAt.indexOf(riser.player().position())))
                .map(riser -> RisingWording.get(riser, way(riser, league),
                        league.league().rules().longTerm()))
                .orElseGet(() -> RisingWording.nobody(risers)));
    }

    private RisingWording.Way way(Riser riser, LeagueWeek league) {
        boolean longTerm = league.league().rules().longTerm();
        if (!longTerm && seasonOver(league)) {
            return RisingWording.Way.SEASON_OVER;
        }
        if (!rostered(league.rosters().stream()).contains(riser.player().playerId())) {
            return RisingWording.Way.PICK_UP;
        }
        if (!tradeWindows.read(league).closed()) {
            return RisingWording.Way.TRADE;
        }
        return longTerm ? RisingWording.Way.WAIT : RisingWording.Way.OUT_OF_REACH;
    }

    private static boolean seasonOver(LeagueWeek league) {
        OptionalInt last = league.lastPlayoffWeek();
        OptionalInt week = league.week().weekNumber();
        return league.snapshot().leagueStatus() == LeagueStatus.COMPLETE
                || last.isPresent() && week.isPresent() && week.getAsInt() > last.getAsInt();
    }

    private List<Riser> risers(WeeklyStats stats, PlayerIdMap ids, int latest,
            LeagueScoring scoring) {
        Map<String, DirectoryPlayer> players = directory.read().map(PlayerDirectory::players)
                .orElse(Map.of());
        Map<String, Players.Draft> drafts = new HashMap<>();
        nflverse.players().map(Players::rows).orElse(List.of()).stream()
                .filter(player -> player.draft() != null)
                .filter(player -> String.valueOf(player.draft().year()).equals(stats.season()))
                .forEach(player -> drafts.put(player.gsisId(), player.draft()));
        Map<String, List<WeeklyStats.StatLine>> byPlayer = stats.rows().stream()
                .filter(line -> PlayerPositions.FLEX.contains(line.position()))
                .collect(Collectors.groupingBy(WeeklyStats.StatLine::gsisId));
        return byPlayer.entrySet().stream().flatMap(entry -> ids
                .sleeperForGsis(entry.getKey()).map(players::get)
                .filter(player -> drafts.containsKey(entry.getKey())
                        || player.rookie().orElse(false))
                .filter(player -> !player.health().rulesOutPlaying())
                .flatMap(player -> RoleGrowth.of(games(entry.getValue(), player.position(),
                                scoring), player.position(), latest)
                        .map(growth -> new Riser(player, growth, Optional.ofNullable(
                                drafts.get(entry.getKey())).map(Players.Draft::round))))
                .stream()).toList();
    }

    private static List<RoleGrowth.Game> games(List<WeeklyStats.StatLine> lines, String position,
            LeagueScoring scoring) {
        return lines.stream().map(line -> new RoleGrowth.Game(line.week(), line.team(),
                line.stats().getOrDefault("rec_tgt", 0.0)
                        + ("RB".equals(position) ? line.stats().getOrDefault("rush_att", 0.0) : 0),
                scoring.price(line.stats(), position).orElse(0.0))).toList();
    }

    private static Set<String> rostered(Stream<RosterSnapshot> teams) {
        Set<String> players = new HashSet<>();
        teams.forEach(team -> Stream.of(team.players(), team.reserve(), team.taxi())
                .forEach(players::addAll));
        return players;
    }
}
