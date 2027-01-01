package otto.dynasty;

/** What every contract answer says the same way, as Telegram HTML. */
final class ContractWording {

    private ContractWording() {
    }

    /** Returns the report that his team might tag him, or blank when he can't leave anyway. */
    static String tag(ContractOutlook player) {
        return player.freeAgentNext() ? player.news().tag().map(report ->
                "%s might use the franchise tag to keep him, %s.".formatted(
                        capitalized(player.team()), report.credit())).orElse("") : "";
    }

    static String capitalized(String text) {
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
