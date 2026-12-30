package otto.ask;

import java.time.Clock;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import otto.traces.Traces;
import otto.traces.Unhelpful;

/**
 * The "Not helpful" button under each chat answer. A tap marks the
 * answer's trace, so the prompts can be improved from the answers that
 * let the user down.
 */
@Component
public class NotHelpful {

    /** Telegram allows 64 bytes, and a trace id with a league id takes 56 at most. */
    private static final Pattern TAP = Pattern.compile("bad:([0-9a-f]{32})(?::(\\d{1,19}))?");

    private static final Logger log = LoggerFactory.getLogger(NotHelpful.class);

    private final Traces traces;
    private final Clock clock;

    public NotHelpful(Traces traces, Clock clock) {
        this.traces = traces;
        this.clock = clock;
    }

    /** Returns what a tap under this answer posts back to the webhook. */
    static String tapFor(String traceId, Optional<String> leagueId) {
        return "bad:" + traceId + leagueId.map(id -> ":" + id).orElse("");
    }

    /**
     * Returns the words to show for a tap, or empty when the tap is for
     * another button.
     *
     * <p>Side effects: saves one mark. Tapping again on the same day
     * replaces it.
     */
    public Optional<String> answer(String callbackData) {
        Matcher tap = TAP.matcher(callbackData);
        if (!tap.matches()) {
            return Optional.empty();
        }
        try {
            traces.saveNow(new Unhelpful(tap.group(1), tap.group(2), clock.instant()));
            return Optional.of("Thanks. I marked that answer as not helpful.");
        } catch (RuntimeException e) {
            log.warn("Could not mark an answer as not helpful", e);
            return Optional.of("I couldn't save that. Tap the button again in a minute.");
        }
    }
}
