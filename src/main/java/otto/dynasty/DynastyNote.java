package otto.dynasty;

/**
 * One answer about where a player stands past this season.
 *
 * @param message the answer as Telegram HTML
 * @param why what it rests on, as Telegram HTML, for when the user asks why
 */
public record DynastyNote(String message, String why) {
}
