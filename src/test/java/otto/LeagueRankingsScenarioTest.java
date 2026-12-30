package otto;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.matchup.DefenseStat;
import otto.matchup.Direction;
import otto.matchup.LeagueRankings;
import otto.matchup.MatchupSourcesFactory;
import otto.matchup.PlayerStat;
import otto.matchup.Position;
import otto.matchup.Ranking;
import otto.matchup.OffenseStat;
import otto.matchup.WeekSpan;
import otto.nflverse.DefenseVersusPositionBuilder;
import otto.nflverse.NflverseFeedService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

/**
 * League ranks read from the stored nflverse feeds.
 *
 * The rankings weekly stats hold five tight ends over weeks 1 to 3:
 * Philadelphia's caught 11 targets in his one game, San Francisco's 24
 * in three, Buffalo's and Atlanta's 18 each, and Green Bay's 9. A wide
 * receiver plays alongside them.
 */
class LeagueRankingsScenarioTest extends WireSeamTest {

    private static final String PHI_TE = "00-0042005";
    private static final String SF_TE = "00-0042001";
    private static final String BUF_TE = "00-0042002";
    private static final String ATL_TE = "00-0042003";
    private static final String GB_TE = "00-0042004";
    private static final String GADSDEN = "00-0040189";
    private static final String LOVE = "00-0036264";
    private static final String PURDY = "00-0036389";
    private static final String RUSH = "00-0035542";

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private DefenseVersusPositionBuilder defenseBuilder;

    @Autowired
    private MatchupSourcesFactory sources;

    private LeagueRankings rankings() {
        return sources.open().rankings();
    }

    private void feedsReady() {
        SleeperStubs.healthyInSeason(sleeper);
        NflverseStubs.healthy(nflverse);
        NflverseStubs.passingSeason(nflverse);
        OutboundStubs.telegramOk(telegram);
    }

    @Test
    void tightEndsRankByTargetsPerGameHoweverSmallTheirSample() {
        feedsReady();
        NflverseStubs.stubCsv(nflverse, NflverseStubs.STATS_2026_PATH,
                "nflverse/stats-player-week-rankings.csv");
        feeds.updateIfDue();

        Ranking tightEnds = rankings().players(PlayerStat.TARGETS_PER_GAME, Position.TE).orElseThrow();

        assertThat(tightEnds.ranked()).extracting(Ranking.Placement::id)
                .containsExactly(PHI_TE, SF_TE, BUF_TE, ATL_TE, GB_TE);
        assertThat(tightEnds.placement(PHI_TE).orElseThrow().value()).isEqualTo(11.0);
        assertThat(tightEnds.placement(SF_TE).orElseThrow().rank()).isEqualTo(2);
        assertThat(tightEnds.placement(ATL_TE).orElseThrow().rank()).isEqualTo(3);
        assertThat(tightEnds.placement(BUF_TE).orElseThrow().rank()).isEqualTo(3);
        assertThat(tightEnds.placement(BUF_TE).orElseThrow().rankFromBottom()).isEqualTo(2);
        assertThat(tightEnds.placement(GB_TE).orElseThrow().sample()).isEqualTo(9);
        assertThat(tightEnds.placement(GB_TE).orElseThrow().rank()).isEqualTo(5);
        // Gadsden is in the healthy play-by-play, but his team's weeks are
        // not in these weekly stats, so his targets are unknown.
        assertThat(tightEnds.unranked()).contains(new Ranking.Unranked(
                GADSDEN, null, Ranking.Reason.MISSING, 0));
        assertThat(tightEnds.population().describe())
                .isEqualTo("of 5 tight ends");
        assertThat(tightEnds.weeks()).isEqualTo(new Ranking.Weeks("2026", false, 1, 3));
        assertThat(tightEnds.stat().direction()).isEqualTo(Direction.HIGHER_IS_BETTER);
    }

    @Test
    void aStatNoStoredSourceHoldsHasNoRanking() {
        feedsReady();
        NflverseStubs.stubCsv(nflverse, NflverseStubs.STATS_2026_PATH,
                "nflverse/stats-player-week-rankings.csv");
        feeds.updateIfDue();

        assertThat(rankings().players(PlayerStat.SNAP_SHARE, Position.TE)).isEmpty();
    }

    @Test
    void defensesRankAgainstAPositionInLeagueScoringWithTheToughestFirst() {
        feedsReady();
        feeds.updateIfDue();
        defenseBuilder.build();

        Ranking backs = rankings().defenses(DefenseStat.POINTS_ALLOWED, Position.RB).orElseThrow();

        Ranking.Placement detroit = backs.placement("DET").orElseThrow();
        assertThat(detroit.value()).isCloseTo(32.5, within(0.001));
        assertThat(detroit.rank()).isEqualTo(4);
        assertThat(detroit.rankFromBottom()).isEqualTo(1);
        Ranking.Placement miami = backs.placement("MIA").orElseThrow();
        assertThat(miami.value()).isCloseTo(13.0, within(0.001));
        assertThat(miami.rank()).isEqualTo(1);
        assertThat(backs.population().describe()).isEqualTo("of 4 defenses");
        assertThat(backs.weeks()).isEqualTo(new Ranking.Weeks("2026", false, 1, 1));
        assertThat(backs.stat().direction()).isEqualTo(Direction.HIGHER_IS_BETTER);
    }

    @Test
    void noDefenseIsRankedAgainstAPositionBeforeTheTableIsBuilt() {
        feedsReady();
        feeds.updateIfDue();

        assertThat(rankings().defenses(DefenseStat.POINTS_ALLOWED, Position.RB)).isEmpty();
    }

    @Test
    void aDefenseStatIsRankedOnlyAgainstThePositionsItDescribes() {
        assertThatThrownBy(() -> rankings().defenses(DefenseStat.BLITZ_RATE, Position.TE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("blitz rate");
    }

    @Test
    void quarterbacksRankByEpaPerDropbackOnceTheyAverageFourteenAWeek() {
        feedsReady();
        feeds.updateIfDue();

        Ranking passers = rankings().players(PlayerStat.EPA_PER_DROPBACK, Position.QB).orElseThrow();

        assertThat(passers.ranked()).extracting(Ranking.Placement::name)
                .containsExactly("Jordan Love", "Josh Allen", "Brock Purdy");
        assertThat(passers.placement(LOVE).orElseThrow().value()).isCloseTo(0.2, within(1e-9));
        assertThat(passers.placement(LOVE).orElseThrow().sample()).isEqualTo(132);
        assertThat(passers.population().describe())
                .isEqualTo("of 3 quarterbacks with at least 56 dropbacks");
        assertThat(passers.unranked()).contains(new Ranking.Unranked(RUSH, "Cooper Rush",
                Ranking.Reason.BELOW_MINIMUM, 46));
    }

    @Test
    void quarterbacksRankByCompletionPercentageOverExpected() {
        feedsReady();
        feeds.updateIfDue();

        Ranking passers = rankings().players(PlayerStat.COMPLETION_OVER_EXPECTED, Position.QB)
                .orElseThrow();

        assertThat(passers.ranked()).extracting(Ranking.Placement::name)
                .containsExactly("Josh Allen", "Jordan Love");
        assertThat(passers.placement(LOVE).orElseThrow().value()).isCloseTo(2.0, within(1e-9));
        assertThat(passers.unranked()).extracting(Ranking.Unranked::id, Ranking.Unranked::reason)
                .contains(tuple(PURDY, Ranking.Reason.MISSING));
    }

    @Test
    void offensesRankByTheirPassRateOverExpectedInNeutralPlays() {
        SleeperStubs.healthyInSeason(sleeper);
        NflverseStubs.chargersUsage(nflverse);
        feeds.updateIfDue();

        Ranking offenses = rankings().teams(OffenseStat.PASS_RATE_OVER_EXPECTED, Position.WR,
                WeekSpan.SEASON).orElseThrow();

        assertThat(offenses.ranked()).extracting(Ranking.Placement::id, Ranking.Placement::sample)
                .containsExactly(tuple("LAC", 22), tuple("SEA", 25));
        assertThat(offenses.placement("LAC").orElseThrow().value())
                .as("12 passes against 13.0880 expected").isCloseTo(-4.9456, within(0.0001));
        assertThat(offenses.placement("SEA").orElseThrow().value())
                .as("12 passes against 15.47 expected").isCloseTo(-13.88, within(0.005));
        assertThat(offenses.population().describe()).isEqualTo("of 2 teams");
    }
}
