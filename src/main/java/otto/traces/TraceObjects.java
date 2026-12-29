package otto.traces;

/**
 * Where traces are kept: a directory on the laptop, a bucket in the
 * deployed assistant. Unlike a Decision Record a trace expires, so
 * nothing here is locked and a delete leaves no older version behind.
 */
public interface TraceObjects {

    /** Stores the bytes under a key, replacing what it held. */
    void put(String key, byte[] bytes);

    /** Removes every object under a key prefix. */
    void deleteAll(String prefix);
}
