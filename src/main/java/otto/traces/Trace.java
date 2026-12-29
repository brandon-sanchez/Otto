package otto.traces;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * The story one question or alert leaves: every model call made for it
 * shares this trace's id and is numbered in the order it started.
 *
 * <p>A trace is bound for as long as the work runs and does not follow
 * work onto another thread by itself; {@link #carried} takes it along.
 */
public final class Trace {

    private static final ScopedValue<Trace> CURRENT = ScopedValue.newInstance();

    /** 32 hex digits, the form OpenTelemetry gives a trace id. */
    private final String id = UUID.randomUUID().toString().replace("-", "");

    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger chatTexts = new AtomicInteger();

    private Trace() {
    }

    /** Runs {@code work} as one trace of its own and returns what it returns. */
    public static <T> T of(Supplier<T> work) {
        return ScopedValue.where(CURRENT, new Trace()).call(work::get);
    }

    /** Returns the trace bound for this work, or a fresh one when none is. */
    public static Trace current() {
        return CURRENT.isBound() ? CURRENT.get() : new Trace();
    }

    /** Returns {@code work} wrapped to belong to this trace, wherever it later runs. */
    public <T> Callable<T> carried(Callable<T> work) {
        return () -> ScopedValue.where(CURRENT, this).call(work::call);
    }

    public String id() {
        return id;
    }

    /**
     * Returns the number of the next chat answer, from 1. A question
     * about several leagues gets several.
     */
    int nextChatText() {
        return chatTexts.incrementAndGet();
    }

    /** Returns the number of the next model call, from 1. */
    public int nextCall() {
        return calls.incrementAndGet();
    }
}
