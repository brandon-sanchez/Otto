package otto.advice;

import java.util.Collection;
import java.util.List;

/** How Otto's sentences join several items and write small counts. */
public final class Prose {

    private static final List<String> NUMBERS = List.of("no", "one", "two", "three", "four",
            "five", "six", "seven", "eight", "nine");

    private Prose() {
    }

    /** Joins items the way a sentence lists them: "A", "A and B", "A, B and C". */
    public static String listed(Collection<String> items) {
        return listed(items, "and");
    }

    /**
     * Joins items with the conjunction the sentence needs, such as "A, B
     * or C". No items join to an empty string.
     */
    public static String listed(Collection<String> items, String conjunction) {
        List<String> values = List.copyOf(items);
        if (values.size() <= 1) {
            return String.join("", values);
        }
        return "%s %s %s".formatted(String.join(", ", values.subList(0, values.size() - 1)),
                conjunction, values.getLast());
    }

    /** Returns a count as a sentence writes it: "no", "one" to "nine", then digits. */
    public static String count(int count) {
        return count < NUMBERS.size() ? NUMBERS.get(count) : String.valueOf(count);
    }
}
