package otto.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;

import otto.storage.OttoJson;
import otto.traces.ModelCall;
import otto.traces.TraceObjects;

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

    public List<String> keys() {
        return List.copyOf(objects.keySet());
    }

    /** Every stored object as text, one after another. */
    public String everything() {
        return String.join("\n", objects.values().stream()
                .map(bytes -> new String(bytes, StandardCharsets.UTF_8)).toList());
    }

    /** The recorded model calls, in the order their traces and calls sort. */
    public List<ModelCall> calls() {
        return objects.values().stream().map(RecordedTraces::call).toList();
    }

    private static ModelCall call(byte[] json) {
        try {
            return OttoJson.MAPPER.readValue(json, ModelCall.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
