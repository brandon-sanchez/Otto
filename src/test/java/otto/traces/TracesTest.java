package otto.traces;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import otto.harness.RecordedTraces;
import otto.records.RedactedCredentials;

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
        }), "777001", new RedactedCredentials(List.of()));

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
        }), "777001", new RedactedCredentials(List.of()));

        long started = System.nanoTime();
        traces.save(CALL);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
        traces.flush();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void theSwitchForSavingChatIsReadBehindTheAnswerAndAFailureKeepsNothing() {
        RecordedTraces stored = new RecordedTraces();
        Traces traces = stored.traces();
        ChatText text = new ChatText("t", Instant.EPOCH, null, new PromptId("chat-brief", "v1"),
                List.of(), "Hi.", false);
        CountDownLatch answered = new CountDownLatch(1);

        Trace.of(() -> {
            traces.saveIf(() -> {
                try {
                    return answered.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    return false;
                }
            }, text, Trace.current());
            traces.saveIf(() -> {
                throw new IllegalStateException("the switch cannot be read");
            }, text, Trace.current());
            return null;
        });
        answered.countDown();
        traces.flush();

        assertThat(stored.chatTexts()).hasSize(1);
    }
}
