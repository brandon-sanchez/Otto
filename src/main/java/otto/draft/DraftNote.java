package otto.draft;

/**
 * One draft answer.
 *
 * @param message the answer as Telegram HTML
 * @param why what it rests on, as Telegram HTML, for when the user asks why
 */
public record DraftNote(String message, String why) {

    /** Returns the answer with one more paragraph at its end, unless that is blank. */
    DraftNote adding(String paragraph) {
        return new DraftNote(Wording.paragraphs(message, paragraph), why);
    }
}
