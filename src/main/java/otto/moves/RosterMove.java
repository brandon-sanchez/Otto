package otto.moves;

import otto.lineup.LineupSwap;

/**
 * An NFL roster move worth one message to the user.
 *
 * @param key names the news, so the same news is never sent twice
 * @param playerId the player on the user's roster the move is about
 * @param team the team whose kickoff ends the message's use, blank when
 *        no kickoff does
 * @param pickupId the free agent the message says to add, or null when
 *        it adds nobody
 * @param settled the lineup choice the message makes between two players,
 *        either way, so no other message reopens it; null when it makes none
 * @param starts the rostered player the message says to start, or null
 * @param fillsSlot the starting slot the message fills, or null
 * @param replaces the player on the user's roster someone else took the work of,
 *        so no bench edge or role alert is sent about him this week; null
 *        when none
 * @param message the message as Telegram HTML: the action, then why
 * @param why the numbers behind it, as Telegram HTML, for a user who asks
 */
public record RosterMove(String key, String playerId, String player, String team,
        String pickupId, LineupSwap settled, String starts, Integer fillsSlot,
        String replaces, String message, String why) {

    /** The fact an Alert's Event records {@link #why} under. */
    public static final String WHY_FACT = "why";
}
