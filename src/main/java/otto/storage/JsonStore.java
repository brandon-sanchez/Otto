package otto.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JavaType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Document storage: one JSON document per name. This class is the
 * storage seam every caller holds. It turns a document into JSON and
 * back and hands the bytes to a {@link DocumentBackend}, so where the
 * bytes live - a directory of files, an object in S3, a row in
 * DynamoDB - is settled in one place.
 *
 * <p>A document whose backend reports a version is parsed once per
 * version: reading it again at the same version returns the value
 * parsed before. Stored documents are immutable values, so sharing one
 * parsed copy between readers is safe.
 *
 * <p>Every name passes through a {@link DocumentNaming} first, which is
 * how one league's copy of a document is kept apart from another's.
 */
@Component
public class JsonStore {

    private final DocumentBackend backend;

    private final DocumentNaming naming;

    /** The last value parsed for each versioned document, by stored name. */
    private final Map<String, Parsed> parsed = new ConcurrentHashMap<>();

    private record Parsed(String version, JavaType type, Object value) {
    }

    /** Returns a store that keeps every document under the name its caller gives. */
    public JsonStore(DocumentBackend backend) {
        this(backend, DocumentNaming.AS_GIVEN);
    }

    @Autowired
    public JsonStore(DocumentBackend backend, DocumentNaming naming) {
        this.backend = backend;
        this.naming = naming;
    }

    public <T> Optional<T> read(String name, Class<T> type) {
        return read(name, OttoJson.MAPPER.constructType(type));
    }

    @SuppressWarnings("unchecked")
    public <T> Optional<T> read(String given, JavaType type) {
        String name = naming.stored(given);
        Optional<DocumentBackend.Versioned> stored = backend.loadVersioned(name);
        if (stored.isEmpty()) {
            parsed.remove(name);
            return Optional.empty();
        }
        String version = stored.get().version();
        Parsed last = parsed.get(name);
        if (version != null && last != null && version.equals(last.version())
                && type.equals(last.type())) {
            return Optional.of((T) last.value());
        }
        T value = parse(name, stored.get().bytes(), type);
        if (version == null) {
            parsed.remove(name);
        } else {
            parsed.put(name, new Parsed(version, type, value));
        }
        return Optional.of(value);
    }

    public void write(String given, Object value) {
        String name = naming.stored(given);
        parsed.remove(name);
        backend.store(name, serialize(name, value));
    }

    /**
     * Replaces the named document with {@code change} applied to it, in
     * one step no other writer can split. When another writer changes
     * the document first, {@code change} runs again on what it wrote.
     *
     * @param change given the stored value, or empty when there is none,
     *        returns the value to store; may run more than once
     * @return the value stored
     * @throws UnsupportedOperationException if the document is kept in a
     *         backend that cannot do this, see
     *         {@link DocumentBackend#storeIfUnchanged}
     */
    public <T> T update(String given, Class<T> type, Function<Optional<T>, T> change) {
        String name = naming.stored(given);
        JavaType javaType = OttoJson.MAPPER.constructType(type);
        parsed.remove(name);
        while (true) {
            Optional<byte[]> held = backend.load(name);
            T next = change.apply(held.map(bytes -> parse(name, bytes, javaType)));
            if (backend.storeIfUnchanged(name, held.orElse(null), serialize(name, next))) {
                return next;
            }
        }
    }

    private static <T> T parse(String name, byte[] bytes, JavaType type) {
        try {
            return OttoJson.MAPPER.readValue(bytes, type);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read stored document " + name, e);
        }
    }

    private static byte[] serialize(String name, Object value) {
        try {
            return OttoJson.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(value);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write stored document " + name, e);
        }
    }

    /** Removes the named document, see {@link DocumentBackend#delete}. */
    public void delete(String given) {
        String name = naming.stored(given);
        parsed.remove(name);
        backend.delete(name);
    }

    /**
     * Takes the named lease, see {@link DocumentBackend#lease}.
     *
     * @return false when another holder's lease is still live
     */
    public boolean lease(String given, Lease lease, Instant now) {
        String name = naming.stored(given);
        parsed.remove(name);
        return backend.lease(name, lease, now);
    }

    /** Ends the holder's lease on {@code name}, see {@link DocumentBackend#release}. */
    public void release(String given, String holder) {
        String name = naming.stored(given);
        parsed.remove(name);
        backend.release(name, holder);
    }

    /**
     * Ends one run, so a backend that batches writes pushes them. The
     * deployed entry points call this once their work is done, failed
     * or not: a Check that half finished still stored what it learned.
     * The local drivers do not, and need not - a laptop's backend
     * stores each document as it comes rather than a run's worth at a
     * time, so there is nothing held back to push.
     */
    public void flush() {
        backend.flush();
    }

    /**
     * Returns a read-only view that reads each document from this store
     * at most once and hands back the same object on every later read.
     * It suits work that reads the same large documents many times over
     * a few seconds, such as building one piece of advice, and that must
     * see one consistent copy of each. Drop it once that work is done,
     * because it never sees a later write.
     *
     * <p>The view is not safe for use by more than one thread at a time.
     * Its {@link #write}, {@link #delete} and {@link #flush} throw
     * {@link UnsupportedOperationException}: a view holds no writes, and
     * flushing through it would push the real store's batched writes
     * from the middle of someone else's run.
     */
    public JsonStore snapshot() {
        return new Snapshot(this);
    }

    private static final class Snapshot extends JsonStore {

        private record Key(String name, JavaType type) {
        }

        private final JsonStore source;

        private final Map<Key, Optional<?>> read = new HashMap<>();

        Snapshot(JsonStore source) {
            super(source.backend, source.naming);
            this.source = source;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> Optional<T> read(String name, JavaType type) {
            return (Optional<T>) read.computeIfAbsent(
                    new Key(source.naming.stored(name), type),
                    key -> source.read(name, type));
        }

        @Override
        public void write(String name, Object value) {
            throw new UnsupportedOperationException("A snapshot is read-only: " + name);
        }

        @Override
        public void delete(String name) {
            throw new UnsupportedOperationException("A snapshot is read-only: " + name);
        }

        @Override
        public <T> T update(String name, Class<T> type, Function<Optional<T>, T> change) {
            throw new UnsupportedOperationException("A snapshot is read-only: " + name);
        }

        @Override
        public void flush() {
            throw new UnsupportedOperationException("A snapshot holds no writes to flush");
        }

        @Override
        public JsonStore snapshot() {
            return this;
        }
    }
}
