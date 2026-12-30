package otto.odds;

import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * One league's regular season so far and the weeks it has left, with
 * each team known by its index.
 *
 * @param scores what each team scored in each played week, by week then team
 * @param opponents who each team plays, by week then team, from the
 *        season's first week through its last
 * @param lineups what each team's best lineup should score in each week
 *        left, by week then team, the next week first
 * @param playoffTeams how many teams make the playoffs
 */
record RemainingSeason(double[][] scores, int[][] opponents, double[][] lineups,
        int playoffTeams) {

    RemainingSeason {
        if (scores.length == 0 || scores.length + lineups.length != opponents.length) {
            throw new IllegalArgumentException("every week needs an opponent and either a score "
                    + "or a projection, and one week must be played");
        }
    }

    int teams() {
        return opponents[0].length;
    }

    int weeksPlayed() {
        return scores.length;
    }

    int weeksLeft() {
        return lineups.length;
    }

    /** Returns the team's wins so far, a tie counted as half a win. */
    double wins(int team) {
        return IntStream.range(0, weeksPlayed()).mapToDouble(week -> {
            double margin = scores[week][team] - scores[week][opponents[week][team]];
            return margin > 0 ? 1 : margin == 0 ? 0.5 : 0;
        }).sum();
    }

    double points(int team) {
        return Arrays.stream(scores).mapToDouble(week -> week[team]).sum();
    }
}
