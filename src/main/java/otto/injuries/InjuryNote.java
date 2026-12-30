package otto.injuries;

/**
 * What to do about one hurt player, as Telegram HTML.
 *
 * @param headline what to do, in bold
 * @param reason how likely he is to play and the next step. It names him, so
 *        it reads on its own away from the headline
 * @param why how often players like him have played, or that Otto can't
 *        say, for a user who asks
 */
public record InjuryNote(String playerId, String player, String headline, String reason, String why) {
}
