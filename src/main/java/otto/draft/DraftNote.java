package otto.draft;

/**
 * One draft answer.
 *
 * @param message the answer as Telegram HTML
 * @param why what it rests on, as Telegram HTML, for when the user asks why
 */
public record DraftNote(String message, String why) {
}
