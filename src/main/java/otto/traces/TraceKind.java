package otto.traces;

import java.time.Duration;
import java.util.regex.Pattern;

/**
 * What a trace is made of. Each kind has a key root of its own, so each
 * expires on its own schedule. The stack spells the roots and days too,
 * in {@code OttoStack}. The most private kind comes first, so an account
 * deletion that is cut short has already deleted it.
 */
enum TraceKind {

    /** What was said in one chat answer. */
    CHAT_TEXT("chat-text", 30),

    /** How each model call went, with no text. */
    CALL("calls", 365),

    /** The answers the user marked as not helpful. */
    UNHELPFUL("unhelpful", 365);

    /** Ids become key segments, so nothing in one may reshape a key. */
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9_-]+");

    private final String root;
    private final int days;

    TraceKind(String root, int days) {
        this.root = root;
        this.days = days;
    }

    /** Returns how long an object of this kind is kept. */
    Duration keptFor() {
        return Duration.ofDays(days);
    }

    String root() {
        return root;
    }

    /**
     * Ends in a slash, so one user's prefix never matches another user
     * whose id merely starts the same way.
     *
     * @throws IllegalArgumentException when the user id could reshape a
     *         key
     */
    String userPrefix(String userId) {
        if (userId == null || !SEGMENT.matcher(userId).matches()) {
            throw new IllegalArgumentException("Not usable in a trace key: " + userId);
        }
        return root + "/user=" + userId + "/";
    }
}
