package otto.traces;

import java.util.List;
import java.util.regex.Pattern;

/** The keys traces are stored under, one user's under one prefix per kind. */
final class TraceKeys {

    /** One object for each model call. */
    static final String CALLS = "calls";

    /** Every kind of object a user has, which {@link TracesPurge} empties. */
    static final List<String> ROOTS = List.of(CALLS);

    /** Ids become key segments, so nothing in one may reshape a key. */
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9_-]+");

    private TraceKeys() {
    }

    /**
     * Ends in a slash, so one user's prefix never matches another user
     * whose id merely starts the same way.
     *
     * @throws IllegalArgumentException when the user id could reshape a
     *         key
     */
    static String userPrefix(String root, String userId) {
        if (userId == null || !SEGMENT.matcher(userId).matches()) {
            throw new IllegalArgumentException("Not usable in a trace key: " + userId);
        }
        return root + "/user=" + userId + "/";
    }
}
