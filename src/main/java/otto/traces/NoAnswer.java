package otto.traces;

import com.fasterxml.jackson.annotation.JsonValue;

/** Why a model call brought back nothing usable. */
public enum NoAnswer {
    /** The call's time was up. */
    TIMEOUT("timeout"),
    /** The provider could not be reached or refused the call. */
    UNREACHABLE("unreachable"),
    /** The model answered with nothing. */
    EMPTY("empty"),
    /** The reply was not in the shape asked for. */
    UNREADABLE("unreadable"),
    /** Otto failed while it handled the response. */
    ERROR("error");

    private final String code;

    NoAnswer(String code) {
        this.code = code;
    }

    /** Returns the reason as a trace stores it. */
    @JsonValue
    public String code() {
        return code;
    }
}
