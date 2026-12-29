package otto.traces;

/** How one model call ended. */
public enum CallEnding {
    /** The answer passed every check. On a second attempt, the correction worked. */
    PASSED,
    /** The answer failed its checks and went back to the model for a correction. */
    SENT_BACK,
    /** The answer failed its checks with no correction left. */
    REJECTED,
    /** Nothing usable came back; {@link ModelCall#reason} says why. */
    NO_USABLE_ANSWER,
    /** The model asked for tools, whose results went back to it. */
    CALLED_TOOLS,
    /** The model asked for one tool, whose checked answer was the reply. */
    ANSWERED_BY_TOOL,
    /** The model wrote text that no check judges: a chat reply or an alert's wording. */
    ANSWERED
}
