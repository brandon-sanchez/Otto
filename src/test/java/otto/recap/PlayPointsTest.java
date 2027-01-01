package otto.recap;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import otto.lineup.LeagueScoring;
import otto.nflverse.Coverage;
import otto.nflverse.PlayByPlay;
import otto.nflverse.PlayByPlay.Extra;
import otto.nflverse.PlayByPlay.ExtraKind;
import otto.nflverse.PlayByPlay.Kind;
import otto.nflverse.PlayByPlay.WipedTouchdown;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class PlayPointsTest {

    private static final Instant AT = Instant.parse("2026-12-30T12:00:00Z");
    private static final String GAME = "2026_16_BUF_DEN";
    private static final FantasyStarter ALLEN = new FantasyStarter("allen", "Josh Allen", "QB",
            "BUF");
    private static final FantasyStarter MOORE = new FantasyStarter("moore", "DJ Moore", "WR",
            "BUF");
    private static final FantasyStarter COOK = new FantasyStarter("cook", "James Cook", "RB",
            "BUF");
    private static final LeagueScoring FULL_PPR = new LeagueScoring(Map.of("rec", 1.0,
            "rec_yd", 0.1, "rec_td", 6.0, "rush_yd", 0.1, "rush_td", 6.0, "pass_yd", 0.04,
            "pass_td", 4.0, "pass_int", -2.0, "fum_lost", -2.0));

    private static PlayByPlay.Opportunity caught(String playId, Integer yards, Boolean touchdown) {
        return new PlayByPlay.Opportunity(GAME, playId, 16, "BUF", "DEN", Kind.TARGET, "moore", 60,
                20, 1, 77, yards, null, null, 4, 0.442, touchdown, null);
    }

    private static PlayByPlay.Dropback thrown(String playId) {
        return new PlayByPlay.Dropback(GAME, playId, 16, "BUF", "DEN", "allen", false, null, null,
                false, false);
    }

    private static Extra extra(String playId, ExtraKind kind, String gsisId, Integer yards,
            Boolean touchdown) {
        return new Extra(GAME, playId, 16, "BUF", kind, gsisId, yards, touchdown, 4, 77, 0.442);
    }

    private static PlayByPlay plays(List<PlayByPlay.Opportunity> rows, List<Extra> extras,
            WipedTouchdown... wiped) {
        return new PlayByPlay("2026", false, AT, AT, new Coverage(1, List.of()), rows,
                List.of(thrown("1"), thrown("2")), List.of(), extras, List.of(wiped));
    }

    @Test
    void aTouchdownPassCountsForBothPlayersALineupStarted() {
        PlayByPlay plays = plays(List.of(caught("1", 46, true)), List.of());

        assertThat(PlayPoints.of(plays, 16, List.of(MOORE), FULL_PPR)).singleElement()
                .satisfies(play -> {
                    assertThat(play.points()).isCloseTo(11.6, within(1e-9));
                    assertThat(play.quarter()).isEqualTo(4);
                    assertThat(play.secondsLeft()).isEqualTo(77);
                });
        assertThat(PlayPoints.of(plays, 16, List.of(MOORE, ALLEN), FULL_PPR)).singleElement()
                .satisfies(play -> assertThat(play.points()).isCloseTo(17.44, within(1e-9)));
        assertThat(PlayPoints.of(plays, 15, List.of(MOORE, ALLEN), FULL_PPR)).isEmpty();
    }

    @Test
    void theLeaguesOwnScoringDecidesTheOrder() {
        PlayByPlay plays = plays(List.of(caught("1", 45, null), caught("2", 3, true)), List.of());
        LeagueScoring longCatches = new LeagueScoring(Map.of("rec_yd", 0.1, "rec_td", 6.0,
                "rec_40p", 5.0));

        assertThat(PlayPoints.of(plays, 16, List.of(MOORE), FULL_PPR))
                .extracting(ScoringPlay::playId).containsExactly("2", "1");
        assertThat(PlayPoints.of(plays, 16, List.of(MOORE), longCatches))
                .extracting(ScoringPlay::playId).containsExactly("1", "2");
    }

    @Test
    void aLateralSplitsTheYardsButThePasserKeepsThemAll() {
        PlayByPlay plays = plays(List.of(caught("1", 10, null)),
                List.of(extra("1", ExtraKind.LATERAL_CATCH, "cook", 20, true)));

        assertThat(PlayPoints.of(plays, 16, List.of(MOORE), FULL_PPR).getFirst().points())
                .isCloseTo(2, within(1e-9));
        assertThat(PlayPoints.of(plays, 16, List.of(COOK), FULL_PPR).getFirst().points())
                .isCloseTo(8, within(1e-9));
        assertThat(PlayPoints.of(plays, 16, List.of(ALLEN), FULL_PPR).getFirst().points())
                .isCloseTo(5.2, within(1e-9));
    }

    @Test
    void aLateralForATouchdownIsToldAsTheWholeScoringPlay() {
        PlayByPlay plays = plays(List.of(caught("1", 10, null)),
                List.of(extra("1", ExtraKind.LATERAL_CATCH, "cook", 20, true)));

        assertThat(PlayPoints.of(plays, 16, List.of(MOORE, ALLEN), FULL_PPR)).singleElement()
                .satisfies(play -> {
                    assertThat(play.type()).isEqualTo(ScoringPlay.Type.PASS);
                    assertThat(play.yards()).isEqualTo(30);
                    assertThat(play.touchdown()).isTrue();
                    assertThat(play.credits().getFirst().starter()).isEqualTo(ALLEN);
                });
    }

    @Test
    void aPassHeDidNotCatchCountsWhereTheLeagueScoresIt() {
        PlayByPlay plays = plays(List.of(caught("1", null, null)), List.of());
        LeagueScoring everyThrow = new LeagueScoring(Map.of("rec_tgt", 0.5, "pass_att", -0.1,
                "pass_inc", -0.3));

        assertThat(PlayPoints.of(plays, 16, List.of(MOORE), everyThrow)).singleElement()
                .satisfies(play -> assertThat(play.points()).isCloseTo(0.5, within(1e-9)));
        assertThat(PlayPoints.of(plays, 16, List.of(ALLEN), everyThrow))
                .extracting(ScoringPlay::type).containsOnly(ScoringPlay.Type.INCOMPLETION)
                .hasSize(2);
        assertThat(PlayPoints.of(plays, 16, List.of(MOORE, ALLEN), FULL_PPR)).isEmpty();
    }

    @Test
    void aFirstDownThatStillCountedIsNotReportedLost() {
        LeagueScoring firstDowns = new LeagueScoring(Map.of("rush_yd", 0.1, "rush_td", 6.0,
                "rush_fd", 1.0));
        PlayByPlay plays = plays(List.of(), List.of(), new WipedTouchdown(GAME, "1", 16, "BUF",
                Kind.CARRY, null, "cook", 45, 35, true, false, false));

        assertThat(PlayPoints.lost(plays, 16, List.of(COOK), firstDowns)).singleElement()
                .satisfies(lost -> assertThat(lost.points()).isCloseTo(7, within(1e-9)));
    }

    @Test
    void aFumbleTakesItsPointsBackFromTheSamePlay() {
        PlayByPlay plays = plays(List.of(caught("1", 50, null)),
                List.of(extra("1", ExtraKind.LOST_FUMBLE, "moore", null, null)));

        assertThat(PlayPoints.of(plays, 16, List.of(MOORE), FULL_PPR)).singleElement()
                .satisfies(play -> assertThat(play.points()).isCloseTo(4, within(1e-9)));
    }

    @Test
    void aWipedTouchdownCostsWhatItWasWorthLessWhatStillCounted() {
        WipedTouchdown gone = new WipedTouchdown(GAME, "1", 16, "BUF", Kind.TARGET, "allen",
                "moore", 3, null, false, false, false);
        WipedTouchdown shortened = new WipedTouchdown(GAME, "2", 16, "BUF", Kind.CARRY, null,
                "cook", 45, 35, true, false, false);
        WipedTouchdown madeUpFor = new WipedTouchdown(GAME, "3", 16, "BUF", Kind.CARRY, null,
                "cook", 5, null, false, true, false);
        PlayByPlay plays = plays(List.of(), List.of(), gone, shortened, madeUpFor);

        assertThat(PlayPoints.of(plays, 16, List.of(MOORE, COOK), FULL_PPR)).isEmpty();
        assertThat(PlayPoints.lost(plays, 16, List.of(MOORE, COOK), FULL_PPR))
                .satisfiesExactly(
                        lost -> assertThat(lost.points()).isCloseTo(7.3, within(1e-9)),
                        lost -> assertThat(lost.points()).isCloseTo(7, within(1e-9)));
    }

    @Test
    void aPasserWhoScoredLaterOnTheDriveLostNothingButHisReceiverDid() {
        PlayByPlay plays = plays(List.of(), List.of(), new WipedTouchdown(GAME, "1", 16, "BUF",
                Kind.TARGET, "allen", "moore", 3, null, false, false, true));

        assertThat(PlayPoints.lost(plays, 16, List.of(ALLEN), FULL_PPR)).isEmpty();
        assertThat(PlayPoints.lost(plays, 16, List.of(ALLEN, MOORE), FULL_PPR)).singleElement()
                .satisfies(lost -> {
                    assertThat(lost.starter()).isEqualTo(MOORE);
                    assertThat(lost.points()).isCloseTo(7.3, within(1e-9));
                });
    }
}
