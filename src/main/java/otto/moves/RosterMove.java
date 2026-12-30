package otto.moves;

import otto.lineup.LineupSwap;

/**
 * An NFL roster move worth one message to the user.
 *
 * @param key names the news, so the same news is never sent twice
 * @param playerId the player on the user's roster the move is about
 * @param team the team whose kickoff ends the message's use
 * @param pickupId the free agent the message says to add, or null when
 *        it adds nobody
 * @param swap the lineup change the message says to make, or null when it
 *        makes none
 * @param fillsHisSlot whether the message says who starts in the player's
 *        slot, so no other message needs to
 * @param message the message as Telegram HTML: the action, then why
 * @param why the numbers behind it, as Telegram HTML, for a user who asks
 */
public record RosterMove(String key, String playerId, String player, String team,
        String pickupId, LineupSwap swap, boolean fillsHisSlot, String message, String why) {

    /** The fact an Alert's Event records {@link #why} under. */
    public static final String WHY_FACT = "why";
}
