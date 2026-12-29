package otto.delivery;

import org.springframework.stereotype.Component;

import otto.storage.JsonStore;

/**
 * Hands out the short ids the inline buttons reference, each one once
 * across every container sharing the store. Each id is persisted before
 * {@link #next()} returns it, so a caller that fails before recording the
 * id leaves a gap in the numbering.
 */
@Component
public class AlertIdSequence {

    private static final String DOCUMENT = "alert-id-sequence";

    private record Sequence(long last) {
    }

    private final JsonStore store;

    public AlertIdSequence(JsonStore store) {
        this.store = store;
    }

    public long next() {
        return store.update(DOCUMENT, Sequence.class,
                held -> new Sequence(held.map(Sequence::last).orElse(0L) + 1)).last();
    }
}
