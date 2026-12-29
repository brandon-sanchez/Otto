package otto.traces;

/**
 * One chat tool the model called.
 *
 * @param durationMs how long it ran, or how long it had run when the
 *        reply's time was up
 */
public record ToolRun(String name, long durationMs, Result result) {

    /** What became of a tool call. */
    public enum Result {
        /** The tool returned its facts. */
        OK,
        /** The tool said why it cannot answer. */
        UNAVAILABLE,
        /** The tool threw, or was still running when the time was up. */
        FAILED
    }
}
