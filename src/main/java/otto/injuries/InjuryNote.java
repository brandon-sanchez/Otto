package otto.injuries;

/**
 * What to do about one hurt player, as Telegram HTML.
 *
 * @param message the action in bold, one plain reason and the next step
 * @param why how often players like him have played, or that Otto can't
 *        say, for a user who asks
 */
public record InjuryNote(String playerId, String player, String message, String why) {
}
