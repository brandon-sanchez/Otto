package otto.ask;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import otto.storage.JsonStore;
import otto.traces.ChatText;
import otto.traces.Trace;
import otto.traces.Traces;

/**
 * Keeps what is said in chat for 30 days, so Otto's prompts can be
 * improved from real questions, and lets the user turn that off with
 * {@code /savechats off}.
 */
@Component
public class SavedChats {

    private static final String DOCUMENT = "saved-chats";

    private static final Pattern COMMAND =
            Pattern.compile("/savechats(?:@\\w+)?(?:\\s+(\\w+))?");

    private static final String ON = """
            I save our chats for 30 days, to learn which answers need work. Send \
            /savechats off to stop, or /deleteaccount to delete what is saved.""";

    private static final String OFF = """
            I don't save our chats. I only remember the last day of messages, so I can \
            follow the conversation. Send /savechats on to let me save them for 30 days.

            Chats saved before you turned this off go within 30 days. Send \
            /deleteaccount to delete them now.""";

    private final JsonStore store;
    private final Traces traces;

    public SavedChats(JsonStore store, Traces traces) {
        this.store = store;
        this.traces = traces;
    }

    private record Switch(boolean on) {
    }

    /**
     * Returns the reply when the message asks about or changes whether
     * chats are saved, or empty when it is a question for the Ask loop.
     *
     * <p>Side effects: one document write when the message says on or
     * off.
     */
    public Optional<String> reply(String message) {
        Matcher command = COMMAND.matcher(message.strip().toLowerCase(Locale.ROOT));
        if (!command.matches()) {
            return Optional.empty();
        }
        String wanted = command.group(1);
        if (List.of("on", "off").contains(wanted == null ? "" : wanted)) {
            store.write(DOCUMENT, new Switch(wanted.equals("on")));
        }
        return Optional.of(on() ? ON : OFF);
    }

    /**
     * Starts saving one chat answer unless the user turned saving off,
     * and returns at once. When the switch cannot be read it saves
     * nothing.
     */
    void save(ChatText text, Trace trace) {
        traces.saveIf(this::on, text, trace);
    }

    private boolean on() {
        return store.read(DOCUMENT, Switch.class).map(Switch::on).orElse(true);
    }
}
