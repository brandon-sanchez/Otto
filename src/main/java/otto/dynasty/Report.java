package otto.dynasty;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Something a news story said about a player.
 *
 * @param reporter who reported it, empty when the story names nobody
 */
record Report(Optional<String> reporter) {

    private static final String NAME = "(?<name>(?!The |Head )[A-Z][a-zA-Z.-]*"
            + "(?: [A-Z][a-zA-Z]*\\.)?(?: [A-Z]'?[a-zA-Z-]{2,}){1,2})";

    private static final List<Pattern> CREDITS = List.of(
            Pattern.compile("\\b(?:[Aa]ccording to|[Pp]er|[Vv]ia) (?:[\\w. ]+'s )?"
                    + "(?:(?:NFL )?(?:insider|reporter) )?" + NAME),
            Pattern.compile("\\b" + NAME + "(?: of [\\w.' ]+?)? (?:reports|reported)\\b(?! (?:to|for|back)\\b)"));

    /** Reads who a sentence credits, such as "according to James Palmer of NFL Network". */
    static Report in(String sentence) {
        return new Report(CREDITS.stream().map(credit -> credit.matcher(sentence))
                .filter(Matcher::find).map(credit -> credit.group("name")).findFirst());
    }

    /** Returns the credit to close a sentence with, such as "according to James Palmer". */
    String credit() {
        return "according to " + reporter.orElse("a recent report");
    }

    /** Returns the start of a sentence that reports it, such as "James Palmer reported that". */
    String opening() {
        return reporter.orElse("A recent story") + " reported that";
    }
}
