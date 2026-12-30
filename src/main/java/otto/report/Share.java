package otto.report;

import java.util.Locale;

/**
 * How many of a number of cases something happened in.
 *
 * @param of the cases counted, never fewer than {@code count}
 */
record Share(long count, long of) {

    /** The z score of a 95% interval. */
    private static final double Z = 1.96;

    /**
     * Returns the share with its counts and the range the true rate
     * could be in, such as {@code 18 of 20, 90% (could be 70% to 97%)}.
     * The range is the 95% Wilson interval, which holds for small
     * counts.
     */
    String withRange() {
        if (of == 0) {
            return "0 of 0";
        }
        double rate = (double) count / of;
        double centre = rate + Z * Z / (2 * of);
        double spread = Z * Math.sqrt(rate * (1 - rate) / of + Z * Z / (4.0 * of * of));
        double scale = 1 + Z * Z / of;
        return "%s (could be %s to %s)".formatted(plain(), percent((centre - spread) / scale),
                percent((centre + spread) / scale));
    }

    /** Returns the share with its counts, such as {@code 18 of 20, 90%}. */
    String plain() {
        return of == 0 ? "0 of 0" : "%d of %d, %s".formatted(count, of,
                percent((double) count / of));
    }

    private static String percent(double rate) {
        return String.format(Locale.ROOT, "%.0f%%", 100 * Math.clamp(rate, 0, 1));
    }
}
