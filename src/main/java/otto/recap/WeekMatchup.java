package otto.recap;

import java.time.Instant;
import java.util.List;

/**
 * One week of the user's league, as far as it has been played.
 *
 * @param label how to name the week in a sentence, such as "last week"
 * @param otherScores what every team but these two scored; empty until every NFL
 *        game that week is over
 * @param missingKickoffs when the games started that have starters from either team
 *        in them but no plays yet, oldest first
 */
public record WeekMatchup(int week, String label, Side user, Side opponent,
        List<Double> otherScores, List<Instant> missingKickoffs) {

    /**
     * @param name what the league calls the manager
     * @param points what Sleeper scored the team
     */
    public record Side(String name, double points, List<Started> lineup) {

        List<FantasyStarter> starters() {
            return lineup.stream().map(Started::starter).toList();
        }
    }

    /** @param points what Sleeper scored him for the team */
    public record Started(FantasyStarter starter, double points) {
    }

    public WeekMatchup {
        otherScores = List.copyOf(otherScores);
        missingKickoffs = List.copyOf(missingKickoffs);
    }

    double margin() {
        return Math.round(Math.abs(user.points() - opponent.points()) * 100) / 100.0;
    }

    boolean won() {
        return margin() > 0 && user.points() > opponent.points();
    }

    long wouldHaveBeaten() {
        return otherScores.stream().filter(points -> points < user.points()).count();
    }
}
