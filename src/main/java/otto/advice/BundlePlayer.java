package otto.advice;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A player the advice may name.
 *
 * @param projectedPoints this week's projection in league scoring, as
 *        the evidence writes it; empty when there is no projection,
 *        which is not a projection of zero
 */
public record BundlePlayer(String playerId, String fullName, Optional<String> projectedPoints) {

    private static final Pattern NAME_SUFFIX = Pattern.compile("(?i)\\s+(?:jr\\.?|sr\\.?|i{2,3}|iv|v)$");

    /** Returns the last word of a full name, leaving out a suffix such as "Jr." or "III". */
    public static String surname(String fullName) {
        String name = NAME_SUFFIX.matcher(fullName).replaceFirst("");
        return name.substring(name.lastIndexOf(' ') + 1);
    }
}
