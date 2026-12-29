package otto.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;

import otto.records.RedactedCredentials;
import otto.storage.OttoJson;
import otto.traces.ChatText;
import otto.traces.ModelCall;
import otto.traces.TraceObjects;
import otto.traces.Traces;
import otto.traces.Unhelpful;

/** Traces kept in memory, to read back what a test's model calls left. */
public class RecordedTraces implements TraceObjects {

    private final Map<String, byte[]> objects = new ConcurrentSkipListMap<>();

    @Override
    public void put(String key, byte[] bytes) {
        objects.put(key, bytes);
    }

    @Override
    public void deleteAll(String prefix) {
        objects.keySet().removeIf(key -> key.startsWith(prefix));
    }

    /** Returns what saves into this, for a test without Spring. */
    public Traces traces() {
        return new Traces(this, "777001", new RedactedCredentials(List.of()));
    }

    public List<String> keys() {
        return List.copyOf(objects.keySet());
    }

    /** Every stored object under a key root as text, one after another. */
    public String textUnder(String root) {
        return String.join("\n", objects.entrySet().stream()
                .filter(object -> object.getKey().startsWith(root))
                .map(object -> new String(object.getValue(), StandardCharsets.UTF_8)).toList());
    }

    /** The recorded model calls, in the order their traces and calls sort. */
    public List<ModelCall> calls() {
        return read("calls/", ModelCall.class);
    }

    /** What was said in each saved chat answer. */
    public List<ChatText> chatTexts() {
        return read("chat-text/", ChatText.class);
    }

    /** The answers marked as not helpful. */
    public List<Unhelpful> unhelpful() {
        return read("unhelpful/", Unhelpful.class);
    }

    private <T> List<T> read(String root, Class<T> type) {
        return objects.entrySet().stream()
                .filter(object -> object.getKey().startsWith(root))
                .map(object -> parse(object.getValue(), type))
                .toList();
    }

    private static <T> T parse(byte[] json, Class<T> type) {
        try {
            return OttoJson.MAPPER.readValue(json, type);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
