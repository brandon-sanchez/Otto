package otto.draft;

import java.util.List;
import java.util.Optional;

/** What to do with one draft pick. */
sealed interface PickCall {

    double ABOUT_EQUAL_MAX_RATIO = 1.10;

    int LONG_SHOT_SAMPLE = 5;

    /**
     * Take this player.
     *
     * @param even the players worth about the same at positions the user
     *        doesn't need
     * @param need the position of his the user has to fill, if any
     * @param runnerUp the next most valuable player left
     * @param best true when nobody left is worth more
     * @param bestOfAll true when nobody in the whole draft is worth more
     */
    record Take(Prospect player, List<Prospect> even, Optional<Need> need,
            Optional<Prospect> runnerUp, boolean best, boolean bestOfAll) implements PickCall {
    }

    /**
     * Take the best player, though he doesn't play the position the user
     * needs, because everyone who does is worth clearly less.
     *
     * @param wanted the best player left at the position, empty when none is
     * @param bestOfAll true when nobody in the whole draft is worth more
     */
    record PassOnNeed(Prospect player, Need need, Optional<Prospect> wanted, boolean bestOfAll)
            implements PickCall {
    }

    /**
     * Nobody left stands out, and most of the best ones left are ones the NFL
     * took late or not at all.
     *
     * @param back the best running back left, the position late picks work out
     *        at most often
     */
    record LongShot(Prospect back) implements PickCall {
    }

    /** Nobody the trade values cover should be left. */
    record NobodyListed() implements PickCall {
    }

    /**
     * Decides what to do with a pick.
     *
     * @param gone how many more players will go before it
     * @param needs the positions to fill, the most pressing first
     */
    static PickCall decide(PlayerPool pool, int gone, List<Need> needs) {
        List<Prospect> left = pool.after(gone);
        if (left.isEmpty()) {
            return new NobodyListed();
        }
        Prospect best = left.getFirst();
        List<Prospect> close = left.stream()
                .filter(player -> best.value() <= player.value() * ABOUT_EQUAL_MAX_RATIO).toList();
        Optional<Prospect> back = left.stream()
                .filter(player -> "RB".equals(player.position())).findFirst();
        if (pool.nflDraftHeld() && close.size() > 1 && back.isPresent() && lateInTheNflDraft(best)
                && left.stream().limit(LONG_SHOT_SAMPLE).filter(PickCall::lateInTheNflDraft).count()
                        > LONG_SHOT_SAMPLE / 2) {
            return new LongShot(back.get());
        }
        boolean bestOfAll = pool.untouched()
                && best.equals(pool.players().getFirst());
        return needs.stream()
                .flatMap(need -> bestAt(need, close).map(player -> take(player, Optional.of(need),
                        needs, close, left, bestOfAll)).stream())
                .findFirst()
                .orElseGet(() -> needs.isEmpty()
                        ? take(best, Optional.empty(), needs, close, left, bestOfAll)
                        : passOn(needs, best, left, bestOfAll));
    }

    private static PickCall take(Prospect player, Optional<Need> need, List<Need> needs,
            List<Prospect> close, List<Prospect> left, boolean bestOfAll) {
        boolean best = player.equals(left.getFirst());
        return new Take(player,
                close.stream().filter(other -> !other.equals(player))
                        .filter(other -> needs.stream().noneMatch(
                                each -> each.position().equals(other.position())))
                        .limit(3).toList(),
                need, left.stream().filter(other -> !other.equals(player)).findFirst(), best,
                best && bestOfAll);
    }

    private static PickCall passOn(List<Need> needs, Prospect best, List<Prospect> left,
            boolean bestOfAll) {
        Need need = needs.stream().filter(each -> bestAt(each, left).isPresent()).findFirst()
                .orElse(needs.getFirst());
        return new PassOnNeed(best, need, bestAt(need, left), bestOfAll);
    }

    private static Optional<Prospect> bestAt(Need need, List<Prospect> players) {
        return players.stream().filter(player -> player.position().equals(need.position()))
                .findFirst();
    }

    private static boolean lateInTheNflDraft(Prospect player) {
        return player.nflRound().map(HitRate::late).orElse(true);
    }
}
