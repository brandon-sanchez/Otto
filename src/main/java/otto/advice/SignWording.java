package otto.advice;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Holds a message that states a below-expected figure, such as a
 * quarterback's -0.19 expected points a dropback, to saying it is below.
 * {@link Quantity} reads a number without its sign, so "adds 0.19" would
 * otherwise pass.
 */
final class SignWording {

    /** Facts whose sign says whether a player or team did better or worse than expected. */
    private static final Pattern AGAINST_EXPECTED = Pattern.compile(
            "(?i)expected|\\bepa|\\bCPOE\\b");

    private static final Pattern SIGNED = Pattern.compile("(?<![\\w.])[-\u2212](?=\\d)");

    private static final Pattern SAID_BELOW = Pattern.compile("(?i)(?<![\\w.])[-\u2212]\\d"
            + "|\\b(?:los(?:e|es|ing|t)|cost(?:s|ing)?|below|under|worse|fewer|less|negative|minus"
            + "|short|shy|behind|trail(?:s|ing)?|down|hurt(?:s|ing)?|run-heavy|low(?:er)?"
            + "|drop(?:s|ped)?)\\b");

    private static final Pattern SENTENCE = Pattern.compile("(?<=[.!?])\\s+|\\n");

    private SignWording() {
    }

    /** Returns one failure, written for the model, or none when the message keeps the rule. */
    static List<String> failures(EvidenceBundle bundle, String message) {
        Set<Quantity> below = Quantity.amountsOf(signed(bundle)
                .filter(value -> SIGNED.matcher(value).lookingAt())
                .map(SignWording::firstWord));
        below.removeAll(Quantity.amountsOf(signed(bundle)
                .filter(value -> !SIGNED.matcher(value).lookingAt())));
        List<String> wrong = SENTENCE.splitAsStream(message)
                .filter(sentence -> !SAID_BELOW.matcher(sentence).find())
                .flatMap(sentence -> Quantity.in(sentence).stream())
                .filter(stated -> below.contains(stated.quantity()))
                .map(Quantity.Stated::text)
                .distinct()
                .toList();
        return wrong.isEmpty() ? List.of() : List.of(("The evidence gives %s with a minus sign; "
                + "say it is below expected, or write the minus sign.").formatted(
                        wrong.stream().collect(Collectors.joining(", "))));
    }

    private static Stream<String> signed(EvidenceBundle bundle) {
        return bundle.evidence().stream().flatMap(item -> item.facts().entrySet().stream()
                .filter(fact -> AGAINST_EXPECTED.matcher(fact.getKey()).find()
                        || AGAINST_EXPECTED.matcher(fact.getValue()).find()
                        || item.facts().values().stream()
                                .anyMatch(value -> value.contains("over expected")))
                .map(Map.Entry::getValue));
    }

    private static String firstWord(String value) {
        return value.split("\\s", 2)[0];
    }
}
