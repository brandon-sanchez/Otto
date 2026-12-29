package otto.advice;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Holds a message that states a figure Otto can only estimate, such as a
 * player's routes, to calling it an estimate. A figure the evidence
 * reports from a source, such as a news story, needs no label.
 */
final class EstimateWording {

    private static final String ESTIMATED = "(estimated)";

    private static final Pattern FIGURE = Pattern.compile("(?i)\\broutes?\\b|\\b[TY]PRR\\b");

    private static final Pattern LABEL = Pattern.compile("(?i)\\bestimat");

    private static final Pattern SENTENCE = Pattern.compile("(?<=[.!?])\\s+|\\n");

    private EstimateWording() {
    }

    /** Returns one failure, written for the model, or none when the message keeps the rule. */
    static List<String> failures(EvidenceBundle bundle, String message) {
        Set<Quantity> estimates = Quantity.amountsOf(bundle.evidence().stream()
                .flatMap(item -> item.facts().values().stream())
                .filter(value -> value.contains(ESTIMATED)));
        boolean unlabelled = SENTENCE.splitAsStream(message)
                .filter(sentence -> FIGURE.matcher(sentence).find()
                        && !LABEL.matcher(sentence).find())
                .flatMap(sentence -> Quantity.in(sentence).stream())
                .anyMatch(stated -> estimates.contains(stated.quantity()));
        return unlabelled ? List.of("Routes and per-route figures are Otto's estimates; say "
                + "\"estimated\" beside them.") : List.of();
    }
}
