package otto.injuries;

/**
 * What to do about one hurt player, as Telegram HTML.
 *
 * @param message the action in bold, one plain reason and the next step
 * @param why what the message rests on, for a user who asks: how players
 *        like him have fared, a rule or a quoted report
 */
public record InjuryNote(String playerId, String player, String message, String why) {
}
