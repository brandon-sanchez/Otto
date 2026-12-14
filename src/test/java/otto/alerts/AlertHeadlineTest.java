package otto.alerts;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class AlertHeadlineTest {

    private static AlertCandidate candidate(AlertCandidate.Source source, String player,
            Map<String, String> facts) {
        return new AlertCandidate(source, "key", "4034", "TB",
                new Recommendation("4034", player, "action", Confidence.MEDIUM, List.of(),
                        List.of()), facts);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "OUT|🔴 <b>Bucky Irving</b> is now Out",
            "IR|🔴 <b>Bucky Irving</b> is now on IR",
            "QUESTIONABLE|🟡 <b>Bucky Irving</b> is now Questionable",
            "DOUBTFUL|🟠 <b>Bucky Irving</b> is now Doubtful",
            "ACTIVE|✅ <b>Bucky Irving</b> is now Active",
            "NOT_ACTIVE|🔔 <b>Bucky Irving</b> is now Not active",
            "SOMETHING_NEW|🔔 <b>Bucky Irving</b> has news"})
    void aStatusChangeTakesTheDotOfItsNewStatus(String to, String headline) {
        assertThat(AlertHeadline.of(candidate(AlertCandidate.Source.TRANSITION, "Bucky Irving",
                Map.of("to", to)))).isEqualTo(headline);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "WILL_NOT_PLAY|🔴 <b>Bucky Irving</b> won't play according to the Buccaneers official injury report",
            "WILL_PLAY|✅ <b>Bucky Irving</b> will play according to the Buccaneers official injury report"})
    void aTeamAnnouncementSaysWhatTheTeamSaidNotSleepersDesignation(String teamSays,
            String headline) {
        assertThat(AlertHeadline.of(candidate(AlertCandidate.Source.TRANSITION, "Bucky Irving",
                Map.of("to", "ACTIVE", OfficialUpdateDetector.ANNOUNCEMENT, "story",
                        OfficialUpdateDetector.TEAM_SAYS, teamSays,
                        OfficialUpdateDetector.ANNOUNCED_IN,
                        "the Buccaneers official injury report"))))
                .isEqualTo(headline);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "ROLE_SLIP|📉 <b>Bucky Irving</b>'s role is slipping",
            "DROP|📉 <b>Bucky Irving</b> was dropped in your league",
            "TRADE|🔁 <b>Trade Alert</b>",
            "COMMISSIONER_EDIT|🔁 <b>Trade in your league</b>",
            "WATCHLIST|👀 <b>Bucky Irving</b>, on your watchlist",
            "LEGALITY|⚠️ <b>Your lineup has a problem</b>",
            "EDGE|⬆️ <b>Your lineup can score more</b>"})
    void eachKindOfNewsHasItsOwnIcon(AlertCandidate.Source source, String headline) {
        assertThat(AlertHeadline.of(candidate(source, "Bucky Irving", Map.of())))
                .isEqualTo(headline);
    }

    @Test
    void aNameThatLooksLikeHtmlIsEscaped() {
        assertThat(AlertHeadline.of(candidate(AlertCandidate.Source.WATCHLIST, "A<b>&B",
                Map.of()))).isEqualTo("👀 <b>A&lt;b&gt;&amp;B</b>, on your watchlist");
    }

    @Test
    void theFinalWarningCountsTheWholeMinutesLeft() {
        Instant kickoff = Instant.parse("2026-09-13T17:00:00Z");

        assertThat(AlertHeadline.finalWarning(kickoff, kickoff.minusSeconds(30 * 60)))
                .isEqualTo("⏰ <b>Locks in 30 min</b>");
        assertThat(AlertHeadline.finalWarning(kickoff, kickoff.minusSeconds(150)))
                .isEqualTo("⏰ <b>Locks in 2 min</b>");
        assertThat(AlertHeadline.finalWarning(kickoff, kickoff))
                .isEqualTo("⏰ <b>Locks in 1 min</b>");
    }

    @Test
    void refreshingAPendingWarningChangesOnlyItsHeadline() {
        Instant kickoff = Instant.parse("2026-09-13T17:00:00Z");
        String stored = "⏰ <b>Locks in 25 min</b>\nStart <b>Josh Jacobs</b>.\nReason";

        assertThat(AlertHeadline.refreshFinalWarning(stored, kickoff, kickoff.minusSeconds(900)))
                .isEqualTo("⏰ <b>Locks in 15 min</b>\nStart <b>Josh Jacobs</b>.\nReason");
    }
}
