package otto.advice;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Holds a message that states a figure Otto can only estimate, such as a
 * player's routes, to calling it an estimate. A figure the evidence reports
 * from a source, such as a news story, needs no label.
 */
final class EstimateWording {

    private static final String ESTIMATED = "(estimated)";

    private static final Pattern FIGURE = Pattern.compile("(?i)\\broutes?\\b|\\b[TY]PRR\\b"
            + "|\\bpersonnel\\b|\\bgroupings?\\b"
            + "|\\b(?:two|three|more)[- ](?:tight[- ]ends?|(?:wide )?receivers?"
            + "|(?:running )?backs?)\\b"
            + "|\\b(?:six|sixth|extra) linem[ae]n\\b");

    /** The number in "12 personnel" names a grouping, so it is no estimate. */
    private static final Pattern GROUPING_NAME = Pattern.compile("\\b\\d\\d personnel\\b");

    private static final Pattern LABEL = Pattern.compile("(?i)\\bestimat");

    private static final Pattern SENTENCE = Pattern.compile("(?<=[.!?])\\s+|\\n");

    private EstimateWording() {
    }

    /** Returns one failure, or none when the message keeps the rule. */
    static List<CheckFailure> failures(EvidenceBundle bundle, String message) {
        Set<Quantity> estimates = Quantity.amountsOf(bundle.evidence().stream()
                .flatMap(item -> item.facts().values().stream())
                .filter(value -> value.contains(ESTIMATED))
                .map(value -> GROUPING_NAME.matcher(value).replaceAll("personnel")));
        boolean unlabelled = SENTENCE.splitAsStream(message)
                .filter(sentence -> FIGURE.matcher(sentence).find()
                        && !LABEL.matcher(sentence).find())
                .flatMap(sentence -> Quantity.in(sentence).stream())
                .anyMatch(stated -> estimates.contains(stated.quantity()));
        return unlabelled ? List.of(AdviceRule.ESTIMATE_WORDING.broken("Routes, per-route "
                + "figures and personnel groupings are Otto's estimates; say \"estimated\" beside "
                + "them.")) : List.of();
    }
}
