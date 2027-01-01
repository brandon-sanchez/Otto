package otto.dynasty;

import otto.dynasty.KeeperChoice.Option;

/**
 * Who to keep and what decided it.
 *
 * @param keep the one to keep; when the reason favors neither, the one
 *        worth more after what keeping him costs
 */
record KeeperCall(Option keep, Option drop, Reason reason) {

    enum Reason {
        NEITHER_ALLOWED,
        /** The league's rules don't let the other one be kept again. */
        ONLY_ONE_ALLOWED,
        /** It isn't clear the other one plays next season. */
        NEWS,
        /** They are worth about the same, and the other one's deal is ending. */
        CONTRACT,
        VALUE,
        /** The other one is worth as much or more, but costs more to keep. */
        COST,
        EITHER
    }

    /** Values this close, as a share of the higher one, count as the same. */
    private static final double SAME_VALUE_GAP = 0.10;

    /** A player worth this many times the other is kept even when the news is bad. */
    private static final int OUTWEIGHS_BAD_NEWS = 2;

    static KeeperCall between(Option one, Option two) {
        if (one.keepable() != two.keepable()) {
            return one.keepable() ? new KeeperCall(one, two, Reason.ONLY_ONE_ALLOWED)
                    : new KeeperCall(two, one, Reason.ONLY_ONE_ALLOWED);
        }
        Option better = one.afterCost() >= two.afterCost() ? one : two;
        Option worse = better == one ? two : one;
        if (!one.keepable()) {
            return new KeeperCall(better, worse, Reason.NEITHER_ALLOWED);
        }
        boolean doubted = better.outlook().news().inDoubt();
        if (doubted != worse.outlook().news().inDoubt()) {
            Option safe = doubted ? worse : better;
            Option doubtful = doubted ? better : worse;
            if (doubtful.value() < OUTWEIGHS_BAD_NEWS * safe.value()) {
                return new KeeperCall(safe, doubtful, Reason.NEWS);
            }
        }
        int close = (int) (SAME_VALUE_GAP * Math.max(better.value(), worse.value()));
        if (better.afterCost() - worse.afterCost() > close) {
            return new KeeperCall(better, worse,
                    better.value() - worse.value() > close ? Reason.VALUE : Reason.COST);
        }
        if (better.mightLeave() && worse.outlook().settled()) {
            return new KeeperCall(worse, better, Reason.CONTRACT);
        }
        if (worse.mightLeave() && better.outlook().settled()) {
            return new KeeperCall(better, worse, Reason.CONTRACT);
        }
        return new KeeperCall(better, worse, Reason.EITHER);
    }

    /** Returns true when the two are close in trade value, whatever keeping them costs. */
    boolean worthTheSame() {
        return Math.abs(keep.value() - drop.value())
                <= SAME_VALUE_GAP * Math.max(keep.value(), drop.value());
    }
}
