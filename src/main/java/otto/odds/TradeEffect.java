package otto.odds;

/**
 * What a trade does to a team's chance of making the playoffs, once it is
 * big enough to say in tenths.
 */
public record TradeEffect(Chance before, Chance after) {

    private static final double SMALLEST = 0.05;

    /** What the rest of the answer says of the trade. */
    public enum Verdict {
        GOOD, EVEN, BAD
    }

    boolean worthSaying() {
        return before.outOfTen() != after.outOfTen()
                && Math.abs(after.probability() - before.probability()) >= SMALLEST;
    }

    /**
     * Writes the change as sentences to add to an answer about the trade.
     *
     * @param verdict decides whether the change is said as one more reason,
     *        as a reason against, or on its own when the trade is even
     */
    public String describe(Verdict verdict) {
        boolean helps = after.probability() > before.probability();
        boolean tenths = !before.nearlyNone() && !after.nearlyNone()
                && !before.nearlyCertain() && !after.nearlyCertain();
        String link = switch (verdict) {
            case GOOD -> helps ? " too" : ", though";
            case BAD -> helps ? ", though" : " too";
            case EVEN -> "";
        };
        return "%s%s. You'd go from %s to %s.".formatted(
                helps ? "This helps you make the playoffs" : "This hurts your playoff chances",
                link, before.words(), tenths ? after.outOfTen() : after.words());
    }
}
