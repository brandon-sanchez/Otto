package otto.injuries;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

final class InjuryNames {

    private static final Set<String> NAMED_ON_THEIR_OWN = Set.of("concussion", "illness");
    private static final Set<String> UNSAID = Set.of("undisclosed", "nir", "other",
            "personal", "rest", "coach's decision", "suspension");
    private static final Set<String> SINGULAR_WITH_S = Set.of("achilles", "biceps", "triceps",
            "illness", "pelvis");

    private InjuryNames() {
    }

    /**
     * Returns the first injury listed, in lower case and singular, such as
     * "rib" for "Ribs, Ankle"; empty when what is listed isn't an injury.
     */
    static Optional<String> bodyPart(String listed) {
        String first = listed.split("[,/(-]", 2)[0].strip().toLowerCase(Locale.ROOT)
                .replaceFirst("^(left|right) ", "");
        return first.isEmpty() || first.startsWith("not injury") || UNSAID.contains(first)
                ? Optional.empty()
                : Optional.of(switch (first) {
                    case "quadricep", "quadriceps" -> "quad";
                    case "achilles" -> "Achilles";
                    default -> first.endsWith("s") && !SINGULAR_WITH_S.contains(first)
                            ? first.substring(0, first.length() - 1) : first;
                });
    }

    static String withArticle(String part) {
        String article = "aeiouA".indexOf(part.charAt(0)) >= 0 ? "an " : "a ";
        return article + part + (NAMED_ON_THEIR_OWN.contains(part) ? "" : " injury");
    }
}
