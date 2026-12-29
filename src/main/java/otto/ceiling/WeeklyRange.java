package otto.ceiling;

import java.util.Map;
import java.util.Optional;

/**
 * How one player's weekly scores spread around his projection: a gamma
 * distribution with the projection as its mean and a spread that grows
 * with it. Weekly scores are right-skewed, so most weeks sit a little
 * below the projection and a long tail runs to the big weeks; a gamma
 * fits the 2019-2025 weekly PPR scores better than a normal or a
 * lognormal at every position.
 *
 * <p>The spread is the weekly standard deviation as a straight line in
 * the projection, fitted per position on 2019-2025 player seasons of 8
 * or more games. The RB, WR and TE lines are the buy-low and sell-high
 * research note's; the QB line was fitted on the same data.
 *
 * <p>The gamma sets only the high side and the boom chance. A player who
 * leaves early or is barely used scores next to nothing more often than a
 * gamma allows, so {@link #floor} and {@link #typicalLow} are straight
 * lines in the projection instead, fitted per position by quantile
 * regression on Sleeper's 2021-2024 full-PPR projections and the scores
 * that followed.
 */
public final class WeeklyRange {

    private record Line(double slope, double base) {

        double at(double projection) {
            return slope * projection + base;
        }
    }

    private record Fit(Line deviation, Line floor, Line typicalLow) {
    }

    private static final Map<String, Fit> FITS = Map.of(
            "QB", new Fit(new Line(0.08, 6.1), new Line(0.59, -3.16), new Line(0.71, -1.01)),
            "RB", new Fit(new Line(0.33, 2.9), new Line(0.50, -2.05), new Line(0.69, -1.74)),
            "WR", new Fit(new Line(0.35, 2.8), new Line(0.49, -2.80), new Line(0.72, -2.76)),
            "TE", new Fit(new Line(0.41, 2.1), new Line(0.43, -2.13), new Line(0.66, -1.87)));

    private final double shape;
    private final double scale;
    private final double floor;
    private final double typicalLow;

    private WeeklyRange(double projection, Fit fit) {
        double deviation = fit.deviation().at(projection);
        this.shape = (projection / deviation) * (projection / deviation);
        this.scale = deviation * deviation / projection;
        this.floor = Math.max(0, fit.floor().at(projection));
        this.typicalLow = Math.max(0, fit.typicalLow().at(projection));
    }

    /**
     * Returns the range around a projection, or empty when the position
     * has no fit or the projection is not above zero.
     *
     * @param projection the projected points for one game, in league scoring
     */
    public static Optional<WeeklyRange> around(String position, double projection) {
        Fit fit = FITS.get(position);
        if (fit == null || !(projection > 0)) {
            return Optional.empty();
        }
        return Optional.of(new WeeklyRange(projection, fit));
    }

    /** Returns the chance, from 0 to 1, that one week scores at least {@code points}. */
    public double chanceOfAtLeast(double points) {
        return points <= 0 ? 1.0 : 1.0 - Gamma.lowerRegularized(shape, points / scale);
    }

    /** Returns the score one week in ten falls to or below, never less than zero. */
    public double floor() {
        return floor;
    }

    /** Returns the score a quarter of weeks fall to or below, never less than zero. */
    public double typicalLow() {
        return typicalLow;
    }

    /** Returns the score a quarter of weeks rise above. */
    public double typicalHigh() {
        return percentile(0.75);
    }

    /** Returns the score one week in ten rises above. */
    public double bigWeek() {
        return percentile(0.90);
    }

    private double percentile(double fraction) {
        return Gamma.inverseLowerRegularized(shape, fraction) * scale;
    }
}
