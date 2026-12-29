package otto.traces;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import otto.OttoProperties;
import otto.records.RedactedCredentials;
import otto.storage.OttoJson;

/**
 * Saves traces. A {@code save} runs behind the work it describes: it
 * never throws and never makes an answer or an alert wait, and one that
 * fails is logged and lost.
 */
@Component
public class Traces {

    private static final Duration FLUSH_LIMIT = Duration.ofSeconds(3);

    private static final Logger log = LoggerFactory.getLogger(Traces.class);

    private final TraceObjects objects;
    private final String userId;
    private final RedactedCredentials credentials;

    private final ExecutorService saving = Executors.newVirtualThreadPerTaskExecutor();

    private final Set<CompletableFuture<Void>> unfinished = ConcurrentHashMap.newKeySet();

    @Autowired
    public Traces(TraceObjects objects, OttoProperties properties,
            RedactedCredentials credentials) {
        this(objects, properties.userId(), credentials);
    }

    public Traces(TraceObjects objects, String userId, RedactedCredentials credentials) {
        this.objects = objects;
        this.credentials = credentials;
        this.userId = userId;
    }

    /** Starts saving how one model call went, and returns at once. */
    public void save(ModelCall call) {
        save(TraceKind.CALL, () -> put(TraceKind.CALL, call.startedAt(),
                numbered(call.traceId(), call.order()), call));
    }

    /**
     * Starts saving what was said in one chat answer, with every
     * credential Otto holds taken out, and returns at once.
     *
     * @param wanted whether to keep it, asked behind the answer too;
     *        when it throws, nothing is kept
     */
    public void saveIf(BooleanSupplier wanted, ChatText text, Trace trace) {
        String name = numbered(text.traceId(), trace.nextChatText());
        save(TraceKind.CHAT_TEXT, () -> {
            if (wanted.getAsBoolean()) {
                put(TraceKind.CHAT_TEXT, text.at(), name, text);
            }
        });
    }

    /**
     * Saves the user's word that an answer did not help before it
     * returns, so the user can be told whether it was kept.
     *
     * @throws RuntimeException when it could not be saved
     */
    public void saveNow(Unhelpful mark) {
        put(TraceKind.UNHELPFUL, mark.at(), mark.leagueId() == null ? mark.traceId()
                : mark.traceId() + "-" + mark.leagueId(), mark);
    }

    private void put(TraceKind kind, Instant at, String name, Object value) {
        objects.put("%s%s/%s.json".formatted(kind.userPrefix(userId),
                LocalDate.ofInstant(at, ZoneOffset.UTC), name), json(value));
    }

    private static String numbered(String traceId, int number) {
        return "%s-%03d".formatted(traceId, number);
    }

    private void save(TraceKind kind, Runnable write) {
        CompletableFuture<Void> save = CompletableFuture.runAsync(write, saving);
        unfinished.add(save);
        save.whenComplete((_, failure) -> {
            unfinished.remove(save);
            if (failure != null) {
                log.warn("Could not save a trace of kind {}", kind, failure);
            }
        });
    }

    /**
     * Waits for the saves already started, for at most three seconds.
     * Lambda freezes a function between runs, so each run calls this
     * once its answers and alerts are out.
     */
    public void flush() {
        try {
            CompletableFuture.allOf(unfinished.toArray(CompletableFuture[]::new))
                    .get(FLUSH_LIMIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (TimeoutException e) {
            log.warn("Left {} traces unsaved after {}", unfinished.size(), FLUSH_LIMIT);
        } catch (ExecutionException e) {
            log.debug("A trace was not saved, and its own save logged why");
        }
    }

    private byte[] json(Object value) {
        try {
            return OttoJson.MAPPER.writeValueAsBytes(
                    credentials.redact(OttoJson.MAPPER.<JsonNode>valueToTree(value)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot write a trace as JSON", e);
        }
    }
}
