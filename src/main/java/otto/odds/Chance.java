package otto.odds;

/**
 * How likely a team is to make the playoffs, said in tenths because the
 * number is no more exact than that.
 *
 * @param probability from 0 to 1
 */
public record Chance(double probability) {

    private static final double NEARLY_NONE = 0.05;
    private static final double NEARLY_CERTAIN = 0.95;

    public Chance {
        if (!(probability >= 0 && probability <= 1)) {
            throw new IllegalArgumentException("a probability runs from 0 to 1");
        }
    }

    /** Returns whether it is under 1 in 20, too small to say in tenths. */
    public boolean nearlyNone() {
        return probability < NEARLY_NONE;
    }

    /** Returns whether it is over 19 in 20, too close to certain to say in tenths. */
    public boolean nearlyCertain() {
        return probability > NEARLY_CERTAIN;
    }

    /** Returns how many times out of 10, 0 only when nearly none and 10 only when nearly certain. */
    public int outOfTen() {
        return nearlyNone() ? 0 : nearlyCertain() ? 10
                : Math.clamp(Math.round(10 * probability), 1, 9);
    }

    /** Returns the chance in words, such as "about 6 times out of 10". */
    public String words() {
        if (nearlyNone()) {
            return "less than 1 time out of 20";
        }
        if (nearlyCertain()) {
            return "more than 19 times out of 20";
        }
        return "about %d %s out of 10".formatted(outOfTen(), outOfTen() == 1 ? "time" : "times");
    }
}
