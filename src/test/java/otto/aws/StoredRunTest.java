package otto.aws;

import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import otto.harness.RecordedTraces;
import otto.storage.DocumentBackend;
import otto.storage.JsonStore;
import otto.traces.CallEnding;
import otto.traces.ModelCall;
import otto.traces.TokenUse;
import otto.traces.Traces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Lambda freezes a function once its run returns, so a run ends with its traces saved. */
class StoredRunTest {

    private static final ModelCall CALL = new ModelCall("t", 1, Instant.EPOCH, null, "chat",
            "v1", "dev", "openai", "gpt-5.6-luna", null, "none", List.of(), TokenUse.UNKNOWN,
            null, null, 1, 1, CallEnding.ANSWERED, null, List.of(), List.of());

    private final RecordedTraces stored = new RecordedTraces() {
        @Override
        public void put(String key, byte[] bytes) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            super.put(key, bytes);
        }
    };
    private final Traces traces = stored.traces();

    private void run(Supplier<String> work) {
        StoredRun.storing(new JsonStore(mock(DocumentBackend.class)), traces, work);
    }

    @Test
    void aRunEndsWithItsTracesSaved() {
        run(() -> {
            traces.save(CALL);
            return "done";
        });

        assertThat(stored.calls()).hasSize(1);
    }

    @Test
    void aRunThatFailsEndsWithItsTracesSavedToo() {
        assertThatThrownBy(() -> run(() -> {
            traces.save(CALL);
            throw new IllegalStateException("the work failed");
        })).hasMessage("the work failed");

        assertThat(stored.calls()).hasSize(1);
    }
}
