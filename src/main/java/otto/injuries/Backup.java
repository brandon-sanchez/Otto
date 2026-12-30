package otto.injuries;

import java.time.Instant;
import java.util.Optional;

import otto.lineup.Slot;

/**
 * Someone who can still replace a Questionable starter once his team names
 * who is inactive.
 *
 * @param pickup whether he is a free agent rather than on the user's bench
 * @param points his projection this week in the user's league
 * @param shift the change to make now so the backup fits; empty when he can
 *        take the starter's slot as it is
 */
record Backup(String playerId, String player, boolean pickup, double points, Instant kickoff,
        Optional<Shift> shift) {

    /**
     * Trades slots between two starters.
     *
     * @param index where in the lineup he moves
     * @param to the slot the Questionable starter moves to, which the backup fits
     * @param mover the starter who takes the Questionable starter's slot
     */
    record Shift(int index, Slot to, String mover, Slot from) {
    }
}
