package otto.matchup;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import otto.nflverse.Coverage;
import otto.nflverse.FtnCharting;
import otto.nflverse.FtnCharting.Formation;
import otto.nflverse.FtnCharting.Snap;
import otto.nflverse.PlayByPlay;
import otto.nflverse.PlayByPlay.RunSide;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class LeaguePlaysTest {

    private static final Instant AT = Instant.parse("2026-10-01T12:00:00Z");
    private static final Coverage NONE = new Coverage(1, List.of());

    private static String game(int week) {
        return "2026_0%d_LAC_SEA".formatted(week);
    }

    private static PlayByPlay playByPlay(int... weeks) {
        List<PlayByPlay.Dropback> dropbacks = new ArrayList<>();
        for (int week : weeks) {
            dropbacks.add(new PlayByPlay.Dropback(game(week), "10", week, "LAC", "SEA",
                    "00-0036355", false, null, null, false, false));
        }
        return new PlayByPlay("2026", false, AT, AT, NONE, List.of(), dropbacks, List.of(),
                List.of(), List.of());
    }

    private static Snap snap(boolean motion) {
        return new Snap("10", Formation.SHOTGUN, 6, motion, false, false, false, false, 4, false);
    }

    private static FtnCharting charting(String season, FtnCharting.Game... games) {
        return new FtnCharting(season, AT, AT, NONE, List.of(), List.of(), List.of(games),
                List.of());
    }

    @Test
    void aSpanCountsOnlyItsOwnWeeks() {
        PlayByPlay plays = playByPlay(1, 2, 3, 4, 5, 6);
        FtnCharting charting = charting("2026",
                new FtnCharting.Game(game(2), List.of(snap(false))),
                new FtnCharting.Game(game(5), List.of(snap(true))));

        LeaguePlays latest = LeaguePlays.of(plays, Optional.of(charting), new WeekSpan(3, 6));
        LeaguePlays season = LeaguePlays.of(plays, Optional.of(charting), WeekSpan.SEASON);

        assertThat(latest.weeks().firstWeek()).isEqualTo(3);
        assertThat(latest.offenses().get("LAC").motion()).isEqualTo(new Rate(1, 1));
        assertThat(season.offenses().get("LAC").motion()).isEqualTo(new Rate(1, 2));
        assertThat(season.defenses().get("SEA").motion()).isEqualTo(new Rate(1, 2));
    }

    @Test
    void aGameFtnHasNotChartedIsLeftOutOfTheRateAndCountedAsMissing() {
        TeamPlays chargers = LeaguePlays.of(playByPlay(1, 2),
                Optional.of(charting("2026", new FtnCharting.Game(game(1), List.of(snap(true))))),
                WeekSpan.SEASON).offenses().get("LAC");

        assertThat(chargers.motion()).isEqualTo(new Rate(1, 1));
        assertThat(chargers.gamesCharted()).isEqualTo(new Rate(1, 2));
    }

    @Test
    void anotherSeasonsChartingIsNeverJoined() {
        TeamPlays chargers = LeaguePlays.of(playByPlay(1),
                Optional.of(charting("2025", new FtnCharting.Game(game(1), List.of(snap(true))))),
                WeekSpan.SEASON).offenses().get("LAC");

        assertThat(chargers.motion().value()).isEmpty();
    }

    private static PlayByPlay.Opportunity run(String playId, Integer yards, RunSide side) {
        return new PlayByPlay.Opportunity(game(1), playId, 1, "LAC", "SEA",
                PlayByPlay.Kind.CARRY, "00-0040666", 50, null, null, null, yards,
                side, null, null, null, null, null);
    }

    private static PlayByPlay.Dropback pass(String playId, Boolean sack, Boolean hit) {
        return new PlayByPlay.Dropback(game(1), playId, 1, "LAC", "SEA", "00-0036355", false,
                null, null, sack, hit);
    }

    private static Snap rushedBy(String playId, int passRushers, boolean quarterbackFault) {
        return new Snap(playId, Formation.SHOTGUN, 6, false, false, false, false, false,
                passRushers, quarterbackFault);
    }

    private static TeamPlays chargers(List<PlayByPlay.Opportunity> runs,
            List<PlayByPlay.Dropback> passes, Snap... snaps) {
        return LeaguePlays.of(new PlayByPlay("2026", false, AT, AT, NONE, runs, passes,
                        List.of(), List.of(), List.of()),
                Optional.of(charting("2026", new FtnCharting.Game(game(1), List.of(snaps)))),
                WeekSpan.SEASON).offenses().get("LAC");
    }

    @Test
    void lineYardsCreditTheBlockingWithTheFirstYardsOfARun() {
        TeamPlays plays = chargers(List.of(
                run("1", -2, RunSide.LEFT),
                run("2", 0, RunSide.LEFT),
                run("3", 3, RunSide.MIDDLE),
                run("4", 7, RunSide.RIGHT),
                run("5", 25, RunSide.RIGHT)), List.of());

        assertThat(plays.lineYards().orElseThrow())
                .isCloseTo((-2.4 + 0 + 3 + (4 + 1.5) + (4 + 3)) / 5, within(1e-9));
        assertThat(plays.lineYards(RunSide.LEFT).orElseThrow()).isCloseTo(-1.2, within(1e-9));
        assertThat(plays.lineYards(RunSide.RIGHT).orElseThrow()).isCloseTo(6.25, within(1e-9));
        assertThat(plays.stuffedRuns()).isEqualTo(new Rate(2, 5));
    }

    @Test
    void aSackTheQuarterbackCausedIsNotHeldAgainstHisLine() {
        TeamPlays plays = chargers(List.of(), List.of(
                pass("1", true, true), pass("2", true, false), pass("3", false, true),
                pass("4", false, false)),
                rushedBy("1", 4, false), rushedBy("2", 3, true), rushedBy("3", 6, false),
                rushedBy("4", 4, false));

        assertThat(plays.sacks()).isEqualTo(new Rate(2, 4));
        assertThat(plays.lineSacks()).isEqualTo(new Rate(1, 4));
        assertThat(plays.quarterbackHits()).isEqualTo(new Rate(2, 4));
        assertThat(plays.hitOrSacked()).isEqualTo(new Rate(3, 4));
        assertThat(plays.hitOrSackedByFourOrFewer()).isEqualTo(new Rate(2, 3));
    }

    @Test
    void anOlderStoredPlayThatSaysNothingOfSacksOrYardsIsNotCountedAsNone() {
        TeamPlays plays = chargers(List.of(run("1", null, null)),
                List.of(pass("2", null, null)));

        assertThat(plays.sacks().value()).isEmpty();
        assertThat(plays.stuffedRuns().value()).isEmpty();
        assertThat(plays.lineYards()).isEmpty();
    }
}
