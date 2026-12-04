package otto.decisions;

import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;

import org.junit.jupiter.api.Test;

import otto.directory.PlayerHealth;
import otto.research.ReturnTimeline;

import static org.assertj.core.api.Assertions.assertThat;

class AbsenceTest {

    private static final ReturnTimeline.Cited STORY = new ReturnTimeline.Cited("Rotowire",
            Optional.empty(), "He is expected to miss time", Instant.parse("2026-11-01T00:00:00Z"));

    private static Absence out(ReturnTimeline timeline) {
        return new Absence(PlayerHealth.OUT, timeline, OptionalInt.of(12), OptionalInt.of(17));
    }

    @Test
    void aPlayerIsOutForWeeksOnlyWhenHisDesignationOrHisNewsSaysSo() {
        assertThat(out(new ReturnTimeline.Unknown()).forWeeks()).isFalse();
        assertThat(out(new ReturnTimeline.WeeksOut(1, 1, STORY)).forWeeks()).isFalse();
        assertThat(out(new ReturnTimeline.WeeksOut(1, 2, STORY)).forWeeks()).isTrue();
        assertThat(out(new ReturnTimeline.ByWeek(13, STORY)).forWeeks()).isFalse();
        assertThat(out(new ReturnTimeline.ByWeek(14, STORY)).forWeeks()).isTrue();
        assertThat(Absence.unreported(PlayerHealth.IR).forWeeks()).isTrue();
    }

    @Test
    void onlyASeasonEndingReportOrAReturnAfterTheFantasyPlayoffsEndsHisSeason() {
        assertThat(out(new ReturnTimeline.SeasonEnding(STORY)).pastFantasyPlayoffs()).isTrue();
        assertThat(out(new ReturnTimeline.WeeksOut(6, 8, STORY)).pastFantasyPlayoffs()).isTrue();
        assertThat(out(new ReturnTimeline.WeeksOut(4, 6, STORY)).pastFantasyPlayoffs()).isFalse();
        assertThat(out(new ReturnTimeline.WeeksOut(2, 4, STORY)).pastFantasyPlayoffs()).isFalse();
        assertThat(out(new ReturnTimeline.ByWeek(18, STORY)).pastFantasyPlayoffs()).isTrue();
        assertThat(out(new ReturnTimeline.NoTimetable(STORY)).pastFantasyPlayoffs()).isFalse();
        assertThat(Absence.unreported(PlayerHealth.IR).pastFantasyPlayoffs()).isFalse();
    }
}
