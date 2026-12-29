package otto.nflverse;

import java.util.OptionalDouble;

/**
 * A quarterback's dropbacks, summed over one game or several. A dropback
 * is a pass attempt, a sack or a scramble.
 *
 * @param dropbacks the dropbacks nflverse gave an EPA
 * @param epa the expected points they added
 * @param ratedThrows the throws nflverse gave a chance of being caught,
 *        which leaves out sacks, scrambles and throwaways
 * @param completionsOverExpected the catches on those throws less the
 *        catches expected, times 100
 */
public record Passing(int dropbacks, double epa, int ratedThrows,
        double completionsOverExpected) {

    static final Passing NONE = new Passing(0, 0, 0, 0);

    static Passing of(PlayByPlay.Dropback play) {
        Double overExpected = play.completionOverExpected();
        return new Passing(1, play.epa(), overExpected == null ? 0 : 1,
                overExpected == null ? 0 : overExpected);
    }

    Passing plus(Passing other) {
        return new Passing(dropbacks + other.dropbacks, epa + other.epa,
                ratedThrows + other.ratedThrows,
                completionsOverExpected + other.completionsOverExpected);
    }

    /** Returns the mean EPA of a dropback; empty when he had none. */
    public OptionalDouble epaPerDropback() {
        return dropbacks == 0 ? OptionalDouble.empty() : OptionalDouble.of(epa / dropbacks);
    }

    /**
     * Returns his completion percentage less the percentage expected, in
     * percentage points; empty when no throw was rated.
     */
    public OptionalDouble completionPercentageOverExpected() {
        return ratedThrows == 0 ? OptionalDouble.empty()
                : OptionalDouble.of(completionsOverExpected / ratedThrows);
    }
}
