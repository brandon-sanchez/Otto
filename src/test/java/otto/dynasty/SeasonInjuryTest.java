package otto.dynasty;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import otto.directory.DirectoryPlayer;
import otto.directory.PlayerHealth;
import otto.research.PlayerResearch;
import otto.research.ResearchItem;

import static org.assertj.core.api.Assertions.assertThat;

/** What Otto takes from real injury stories, and close variations of them. */
class SeasonInjuryTest {

    private static final Instant NOW = Instant.parse("2026-12-31T20:00:00Z");
    private static final String OUT = "Achane is out for the season.";

    private static Optional<SeasonInjury> read(String bodyPart, String... newestFirst) {
        List<ResearchItem> stories = Arrays.stream(newestFirst).map(detail -> new ResearchItem(
                "rotoballer:" + detail.hashCode(), "rotoballer", null, "An update", detail, null,
                Instant.parse("2026-11-11T15:00:00Z"), NOW, detail, null, Set.of())).toList();
        return SeasonInjury.in(new PlayerResearch("9226", stories), new DirectoryPlayer("9226",
                "De'Von Achane", "RB", "MIA", PlayerHealth.IR, Optional.empty(),
                Optional.of(bodyPart)), NOW);
    }

    @Test
    void theWeekComesFromTheStoryThatNamesIt() {
        assertThat(read("Knee - ACL", "Achane was diagnosed with a torn ACL and will miss the "
                        + "remainder of the season.",
                "Achane tore the ACL in his left knee in the Week 3 loss to the Chiefs."))
                .contains(new SeasonInjury(Optional.of("ACL"), OptionalInt.of(3)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Achane tore his left ACL on Sunday.", "Achane has an ACL tear.",
            "Achane has a torn ACL."})
    void aTearIsReadHoweverItIsWorded(String story) {
        assertThat(read("Knee", OUT, story))
                .contains(new SeasonInjury(Optional.of("ACL"), OptionalInt.empty()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"The Dolphins fear Achane tore his ACL.",
            "Achane tore his ACL in 2024.", "Achane did not suffer a torn ACL.",
            "Ollie Gordon tore an ACL on Sunday."})
    void aTearThatIsFearedOldDeniedOrSomeoneElsesIsNotHis(String story) {
        assertThat(read("Knee", OUT, story))
                .contains(new SeasonInjury(Optional.empty(), OptionalInt.empty()));
    }

    @Test
    void aTearSleeperDoesNotListIsNotHis() {
        assertThat(read("Shoulder", OUT, "He tore his ACL in college.").orElseThrow().torn())
                .isEmpty();
    }

    @Test
    void aPlayerDueBackHasNoSeasonInjury() {
        assertThat(read("Knee", "Achane is expected to miss four weeks.")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Achane, who tore his ACL, is targeting a Week 1 return.",
            "Achane (torn ACL) has been ruled out for Week 4.",
            "Achane tore his ACL and will have surgery in Week 5."})
    void aWeekThatIsNotWhenHeWasHurtIsLeftOut(String story) {
        assertThat(read("Knee", OUT, story))
                .contains(new SeasonInjury(Optional.of("ACL"), OptionalInt.empty()));
    }

    @Test
    void anEarlierWeekInTheSentenceIsNotWhenHeWasHurt() {
        assertThat(read("Knee", OUT, "After missing the Week 7 game, Achane tore the ACL in his "
                + "left knee in the Week 8 loss.").orElseThrow().week()).hasValue(8);
    }
}
