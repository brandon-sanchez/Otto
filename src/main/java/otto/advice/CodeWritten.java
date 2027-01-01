package otto.advice;

import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Lays out an answer that code writes: a bold headline, then short paragraphs. */
public final class CodeWritten {

    private CodeWritten() {
    }

    /** Puts a blank line between the paragraphs that have something to say. */
    public static String paragraphs(String... paragraphs) {
        return Stream.of(paragraphs).filter(paragraph -> !paragraph.isBlank())
                .collect(Collectors.joining("\n\n"));
    }

    /** Writes a headline, whose full stop a name such as "Omar Cooper Jr." already brings. */
    public static String headline(String html) {
        return "<b>" + html + (html.endsWith(".") ? "" : ".") + "</b>";
    }

    /** Returns what to call a player after his full name, such as "St. Brown". */
    public static String lastName(String fullName) {
        String surname = BundlePlayer.surname(fullName);
        boolean saintName = fullName.contains(" St. " + surname);
        return saintName ? "St. " + surname : surname;
    }
}
