package otto.odds;

import java.io.IOException;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import otto.harness.Fixtures;
import otto.storage.OttoJson;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Holds the simulation to the Python one that was tested against who made the
 * playoffs in 288 public Sleeper leagues.
 *
 * <p>{@code odds/remaining-seasons.json} holds nine of those leagues, 8 to 14
 * teams with 4 to 8 playoff spots and 3 to 12 weeks played, with nothing that
 * names a league, a team or a player. Each has the scores so far, the schedule,
 * the projected points of each team's best lineup in the weeks left, and the
 * chance the Python gave each team over 400,000 runs.
 */
class SeasonSimulationTest {

    private static final int MANY_RUNS = 200_000;

    private record Case(int playoffTeams, double[][] scores, int[][] opponents,
            double[][] lineups, double[] chances) {

        RemainingSeason season() {
            return new RemainingSeason(scores, opponents, lineups, playoffTeams);
        }
    }

    @Test
    void theChancesMatchTheTestedPython() throws IOException {
        for (Case league : cases()) {
            SeasonSimulation.Outcome outcome =
                    SeasonSimulation.play(league.season(), 0, 397, MANY_RUNS);

            for (int team = 0; team < league.chances().length; team++) {
                assertThat(outcome.chance(team)).as("team %d of %d", team, league.chances().length)
                        .isCloseTo(league.chances()[team], within(0.007));
            }
        }
    }

    @Test
    void theSameSeedGivesTheSameAnswer() throws IOException {
        RemainingSeason season = cases().getFirst().season();

        assertThat(SeasonSimulation.play(season, 2, 5, SeasonSimulation.RUNS).madeIt())
                .isEqualTo(SeasonSimulation.play(season, 2, 5, SeasonSimulation.RUNS).madeIt())
                .isNotEqualTo(SeasonSimulation.play(season, 2, 6, SeasonSimulation.RUNS).madeIt());
    }

    @Test
    void winningAGameHelpsAndTheTwoResultsAverageToTheChance() throws IOException {
        for (Case league : cases()) {
            SeasonSimulation.Outcome outcome =
                    SeasonSimulation.play(league.season(), 1, 397, SeasonSimulation.RUNS);

            for (int week = 0; week < league.lineups().length; week++) {
                double won = (double) outcome.won()[week] / outcome.runs();
                assertThat(outcome.chanceIfWon(week))
                        .isGreaterThanOrEqualTo(outcome.chanceIfLost(1, week));
                assertThat(won * outcome.chanceIfWon(week)
                        + (1 - won) * outcome.chanceIfLost(1, week))
                        .isCloseTo(outcome.chance(1), within(1e-9));
            }
        }
    }

    @Test
    void aWeekThatAlmostAlwaysGoesOneWayHasNoSwing() {
        SeasonSimulation.Outcome outcome = new SeasonSimulation.Outcome(10_000,
                new int[] {8_000}, new int[] {10_000, 9_950, 5_000}, new int[] {8_000, 7_990, 4_500});

        assertThat(outcome.swing(0, 0)).isEmpty();
        assertThat(outcome.swing(0, 1)).isEmpty();
        assertThat(outcome.swing(0, 2).orElseThrow()).isCloseTo(0.2, within(1e-9));
    }

    @Test
    void everyRunFillsEverySpot() throws IOException {
        for (Case league : cases()) {
            SeasonSimulation.Outcome outcome =
                    SeasonSimulation.play(league.season(), 0, 1, SeasonSimulation.RUNS);

            assertThat(IntStream.of(outcome.madeIt()).sum())
                    .isEqualTo(outcome.runs() * league.playoffTeams());
        }
    }

    private static List<Case> cases() throws IOException {
        List<Case> cases = List.of(OttoJson.MAPPER.readValue(
                Fixtures.read("odds/remaining-seasons.json"), Case[].class));
        assertThat(cases).hasSize(9);
        return cases;
    }
}
