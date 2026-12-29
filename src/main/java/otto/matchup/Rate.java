package otto.matchup;

import java.util.List;
import java.util.OptionalDouble;
import java.util.function.Predicate;

/**
 * How many of a team's plays did something, out of the plays that could have.
 *
 * @param count the plays that did
 * @param of the plays that could have
 */
public record Rate(int count, int of) {

    static <T> Rate of(List<T> plays, Predicate<T> did) {
        return new Rate((int) plays.stream().filter(did).count(), plays.size());
    }

    /** Returns the rate from 0 to 1; empty when no play could have. */
    public OptionalDouble value() {
        return Ratio.of(count, of);
    }
}
