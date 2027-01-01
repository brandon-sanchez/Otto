package otto.draft;

import java.util.Comparator;
import java.util.List;

/**
 * Everyone a draft can still take, the most valuable first.
 *
 * @param rookies true when it is the incoming class alone
 * @param untouched true while the draft hasn't taken anyone
 * @param turnsKnown true when the order players go in comes from real drafts,
 *        false when it is guessed from what they are worth
 * @param nflDraftHeld true once the NFL has drafted the class; always false
 *        for a pool of every player
 * @param ageDays how old the values are
 */
record PlayerPool(List<Prospect> players, boolean rookies, boolean untouched,
        boolean turnsKnown, boolean nflDraftHeld, long ageDays) {

    PlayerPool {
        players = players.stream()
                .sorted(Comparator.comparingInt(Prospect::value).reversed()
                        .thenComparingInt(Prospect::turn))
                .toList();
    }

    /** Returns who should be left once this many more players have gone. */
    List<Prospect> after(int gone) {
        return players.stream().filter(player -> player.turn() > gone).toList();
    }
}
