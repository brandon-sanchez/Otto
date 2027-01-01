package otto.format;

/** Ends sentences that a name from outside Otto can finish. */
public final class Sentence {

    private Sentence() {
    }

    /**
     * Returns the sentence with a period at its end, and only one when its last word
     * brings its own, as "Marvin Harrison Jr." does.
     */
    public static String end(String sentence) {
        return sentence.endsWith(".") ? sentence : sentence + ".";
    }
}
