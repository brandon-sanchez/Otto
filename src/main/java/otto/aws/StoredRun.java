package otto.aws;

import java.util.function.Supplier;

import otto.storage.JsonStore;
import otto.traces.Traces;

/**
 * One invocation's work, and the store call that keeps what it learned.
 * A run that failed part way still stores - a Check that read the
 * Snapshot and then lost a feed has learned the Snapshot. A store that
 * fails as well never hides why the run failed: it is attached to the
 * first failure rather than thrown over it.
 *
 * <p>The run ends by waiting, for a few seconds at most, for its traces
 * to be saved. Everything the user gets has been sent by then.
 */
final class StoredRun {

    private StoredRun() {
    }

    static <T> T storing(JsonStore store, Traces traces, Supplier<T> work) {
        try {
            return storing(store, work);
        } finally {
            traces.flush();
        }
    }

    private static <T> T storing(JsonStore store, Supplier<T> work) {
        T outcome;
        try {
            outcome = work.get();
        } catch (RuntimeException failure) {
            try {
                store.flush();
            } catch (RuntimeException alsoFailed) {
                failure.addSuppressed(alsoFailed);
            }
            throw failure;
        }
        store.flush();
        return outcome;
    }
}
