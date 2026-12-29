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

import static org.assertj.core.api.Assertions.assertThat;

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
        return new PlayByPlay("2026", false, AT, AT, NONE, List.of(), dropbacks, List.of());
    }

    private static Snap snap(boolean motion) {
        return new Snap("10", Formation.SHOTGUN, 6, motion, false, false, false, false, 4, false);
    }

    private static FtnCharting charting(String season, FtnCharting.Game... games) {
        return new FtnCharting(season, AT, AT, NONE, List.of(), List.of(), List.of(games));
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
}
