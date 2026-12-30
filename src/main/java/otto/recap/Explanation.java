package otto.recap;

/**
 * Why a played week went the way it did, as Telegram HTML.
 *
 * @param message what happened in bold, the plain reason, then what to do
 * @param why the numbers behind it, for a user who asks for more; it adds
 *        to the message and never repeats it
 */
public record Explanation(String message, String why) {
}
