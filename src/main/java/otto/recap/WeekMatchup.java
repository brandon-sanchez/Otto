package otto.recap;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * One matchup of the user's league, as far as it has been played.
 *
 * @param week the NFL week, or the second one when both weeks of a round are in
 * @param lastWeek true when {@code week} is the last one played
 * @param otherScores what every team but these two scored, by roster id; empty until
 *        every NFL game that week is over
 * @param missingKickoffs when the games started that have starters from either team
 *        in them and aren't in yet, oldest first
 */
public record WeekMatchup(int week, Length length, boolean lastWeek, Side user,
        Side opponent, Map<Integer, Double> otherScores, List<Instant> missingKickoffs) {

    /** How much of the matchup these scores cover. */
    public enum Length {
        /** All of it. */
        ONE_WEEK,
        /** The first of the two weeks a playoff round is played over. */
        FIRST_OF_TWO,
        /** Both weeks of that round. */
        BOTH_WEEKS
    }

    /**
     * @param name what the league calls the manager
     * @param points the score that counts, which the commissioner may have set
     */
    public record Side(String name, double points, List<Started> lineup) {

        List<FantasyStarter> starters() {
            return lineup.stream().map(Started::starter).toList();
        }

        /** Returns what the starters scored together, whatever the commissioner did. */
        double played() {
            return lineup.stream().mapToDouble(Started::points).sum();
        }

        boolean changedByCommissioner() {
            return hundredths(points - played()) != 0;
        }

        private Side plus(Side other) {
            Map<FantasyStarter, Double> both = new LinkedHashMap<>();
            Stream.of(this, other).flatMap(side -> side.lineup.stream()).forEach(started ->
                    both.merge(started.starter(), started.points(), Double::sum));
            return new Side(name, points + other.points, both.entrySet().stream()
                    .map(entry -> new Started(entry.getKey(), entry.getValue())).toList());
        }
    }

    /** @param points what Sleeper scored him for the team */
    public record Started(FantasyStarter starter, double points) {
    }

    public WeekMatchup {
        otherScores = Map.copyOf(otherScores);
        missingKickoffs = List.copyOf(missingKickoffs);
    }

    /** Returns this week and the next one of the same round as one matchup. */
    WeekMatchup plus(WeekMatchup next) {
        Map<Integer, Double> others = new HashMap<>(next.otherScores);
        others.keySet().retainAll(otherScores.keySet());
        others.replaceAll((roster, points) -> points + otherScores.get(roster));
        return new WeekMatchup(next.week, Length.BOTH_WEEKS, next.lastWeek, user.plus(next.user),
                opponent.plus(next.opponent), others,
                Stream.concat(missingKickoffs.stream(), next.missingKickoffs.stream()).toList());
    }

    /** Returns how to name the time it covers in a sentence, such as "last week". */
    String when() {
        return length == Length.BOTH_WEEKS
                ? lastWeek ? "over the last two weeks" : "over those two weeks"
                : lastWeek ? "last week" : "that week";
    }

    double margin() {
        return Math.abs(hundredths(user.points() - opponent.points())) / 100.0;
    }

    boolean won() {
        return hundredths(user.points() - opponent.points()) > 0;
    }

    /** Returns whether the lineups alone would have given another result. */
    boolean decidedByCommissioner() {
        return Long.signum(hundredths(user.points() - opponent.points()))
                != Long.signum(hundredths(user.played() - opponent.played()));
    }

    private static long hundredths(double points) {
        return Math.round(points * 100);
    }

    double shareBeaten() {
        return (double) wouldHaveBeaten() / otherScores.size();
    }

    boolean goodScore() {
        return 2 * wouldHaveBeaten() >= otherScores.size();
    }

    long wouldHaveBeaten() {
        return otherScores.values().stream().filter(points -> points < user.points()).count();
    }
}
