package otto.injuries;

/**
 * What to do about one hurt player, as Telegram HTML.
 *
 * @param headline what to do, in bold
 * @param reason how likely he is to play or when he may be back, then the next step
 * @param why what the note rests on, for a user who asks: how players
 *        like him have fared, a rule or a quoted report
 */
public record InjuryNote(String playerId, String player, String headline, String reason,
        String why) {

    /** The headline and the reason as one message. */
    public String message() {
        return headline + "\n\n" + reason;
    }
}
