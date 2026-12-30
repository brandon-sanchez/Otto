package otto.traces;

/**
 * Where traces are kept: a directory on the laptop, a bucket in the
 * deployed assistant. Unlike a Decision Record a trace expires, so
 * nothing here is locked and a delete leaves no older version behind.
 */
public interface TraceObjects {

    /**
     * Stores the bytes under a key, replacing what it held.
     *
     * @param key a {@link TraceKind}'s user prefix, then the day as
     *        {@code 2026-12-29/}, then the object's name
     */
    void put(String key, byte[] bytes);

    /** Removes every object under a key prefix. */
    void deleteAll(String prefix);
}
