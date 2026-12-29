package otto.traces;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class TracesTest {

    private static final ModelCall CALL = new ModelCall("abc", 1,
            Instant.parse("2026-12-30T01:00:00Z"), null, "chat", "v", "dev", "openai", "m", null,
            "none", List.of(), TokenUse.UNKNOWN, null, null, 5, 1, CallEnding.ANSWERED, null,
            List.of(), List.of());

    private static TraceObjects storing(Runnable put) {
        return new TraceObjects() {
            @Override
            public void put(String key, byte[] bytes) {
                put.run();
            }

            @Override
            public void deleteAll(String prefix) {
            }
        };
    }

    @Test
    void aStoreThatFailsNeverReachesTheCaller() {
        Traces traces = new Traces(storing(() -> {
            throw new IllegalStateException("bucket gone");
        }), "777001");

        assertThatCode(() -> {
            traces.save(CALL);
            traces.flush();
        }).doesNotThrowAnyException();
    }

    @Test
    void aStoreThatHangsHoldsUpNeitherTheSaveNorTheRunForLong() {
        CountDownLatch never = new CountDownLatch(1);
        Traces traces = new Traces(storing(() -> {
            try {
                never.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }), "777001");

        long started = System.nanoTime();
        traces.save(CALL);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
        traces.flush();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    }
}
