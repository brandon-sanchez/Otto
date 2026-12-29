package otto.nflverse;

import java.util.function.BinaryOperator;

/**
 * A player's part of his team's work in the situations that decide fantasy
 * weeks, summed over the games he played.
 *
 * @param twoMinuteTargets targets with
 *        {@value PlayByPlay#TWO_MINUTE_DRILL_SECONDS} seconds or fewer left in
 *        either half or in overtime
 * @param insideTenTargets targets snapped at or inside the opponent's
 *        {@value #INSIDE_TEN}
 * @param insideFiveTargets the inside-ten targets snapped at or inside the
 *        {@value #INSIDE_FIVE}
 * @param insideTenCarries carries snapped at or inside the opponent's
 *        {@value #INSIDE_TEN}
 * @param insideFiveCarries the inside-ten carries snapped at or inside the
 *        {@value #INSIDE_FIVE}
 */
public record Situations(Part thirdDownTargets, Part twoMinuteTargets, Part insideTenTargets,
        Part insideFiveTargets, Part insideTenCarries, Part insideFiveCarries) {

    public static final int INSIDE_TEN = 10;

    public static final int INSIDE_FIVE = 5;

    static final Situations NONE = new Situations(Part.NONE, Part.NONE, Part.NONE, Part.NONE,
            Part.NONE, Part.NONE);

    /** His count of a kind of play and his whole team's, his included. */
    public record Part(int his, int team) {

        private static final Part NONE = new Part(0, 0);

        private static Part of(boolean counts) {
            return counts ? new Part(1, 1) : NONE;
        }

        private Part plus(Part other) {
            return new Part(his + other.his, team + other.team);
        }

        private Part outOf(Part whole) {
            return new Part(his, whole.team);
        }
    }

    static Situations of(PlayByPlay.Opportunity play) {
        boolean target = play.kind() == PlayByPlay.Kind.TARGET;
        boolean carry = play.kind() == PlayByPlay.Kind.CARRY;
        boolean insideTen = play.yardline100() <= INSIDE_TEN;
        boolean insideFive = play.yardline100() <= INSIDE_FIVE;
        return new Situations(Part.of(target && play.down() != null && play.down() == 3),
                Part.of(target && play.halfSecondsRemaining() != null
                        && play.halfSecondsRemaining() <= PlayByPlay.TWO_MINUTE_DRILL_SECONDS),
                Part.of(target && insideTen), Part.of(target && insideFive),
                Part.of(carry && insideTen), Part.of(carry && insideFive));
    }

    Situations plus(Situations other) {
        return with(other, Part::plus);
    }

    /** Returns his counts beside the whole team's, given every play of the team. */
    Situations outOf(Situations team) {
        return with(team, Part::outOf);
    }

    private Situations with(Situations other, BinaryOperator<Part> each) {
        return new Situations(each.apply(thirdDownTargets, other.thirdDownTargets),
                each.apply(twoMinuteTargets, other.twoMinuteTargets),
                each.apply(insideTenTargets, other.insideTenTargets),
                each.apply(insideFiveTargets, other.insideFiveTargets),
                each.apply(insideTenCarries, other.insideTenCarries),
                each.apply(insideFiveCarries, other.insideFiveCarries));
    }
}
