package otto.advice;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class MatchupWordingTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "Caleb Douglas has a 24% target share, but his Denver matchup is red for wide receivers.",
            "It's a green matchup for him.",
            "Chicago's defense looks yellow against tight ends this week.",
            "His remaining schedule is orange."})
    void aMatchupDescribedByColourFails(String message) {
        assertThat(MatchupWording.failures(message)).singleElement().asString()
                .contains("Never describe a matchup by a colour");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "He faces a tough matchup with Green Bay this week: 🔴 <b>3rd</b> against WRs.",
            "He's a red-hot waiver add, and the matchup is easy.",
            "Start him. He had a great week."})
    void aMatchupInWordsPasses(String message) {
        assertThat(MatchupWording.failures(message)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "1, 🔴", "8, 🔴", "9, 🟠", "16, 🟠", "17, 🟡", "24, 🟡", "25, 🟢", "32, 🟢"})
    void aDefenseRankWithTheDotOfItsBandPasses(int rank, String dot) {
        String message = "He faces a matchup with Denver this week: %s <b>%s</b> against WRs."
                .formatted(dot, Ordinal.of(rank));

        assertThat(MatchupWording.failures(message)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"8, 🟠", "9, 🔴", "17, 🟢", "25, 🟡"})
    void aDefenseRankWithAnotherBandsDotFails(int rank, String wrongDot) {
        String message = "He faces Denver this week: %s <b>%s</b> against RBs."
                .formatted(wrongDot, Ordinal.of(rank));

        assertThat(MatchupWording.failures(message)).singleElement().asString()
                .contains("\"%s against RBs\"".formatted(Ordinal.of(rank)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "He faces a tough matchup with Denver this week, 3rd against TEs.",
            "Denver ranks <b>3rd</b> against TEs."})
    void aDefenseRankWithNoDotFails(String message) {
        assertThat(MatchupWording.failures(message)).singleElement().asString()
                .contains("🔴 3rd against TEs");
    }
}
