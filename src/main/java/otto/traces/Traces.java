package otto.traces;

import java.time.Duration;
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

import com.fasterxml.jackson.core.JsonProcessingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import otto.OttoProperties;
import otto.storage.OttoJson;

/**
 * Saves traces behind the work they describe. A save never throws and
 * never makes an answer or an alert wait: it runs on its own thread, and
 * one that fails is logged and lost.
 */
@Component
public class Traces {

    /** Two failed tries of one S3 write take longer, so a dead bucket costs only this. */
    private static final Duration FLUSH_LIMIT = Duration.ofSeconds(3);

    private static final Logger log = LoggerFactory.getLogger(Traces.class);

    private final TraceObjects objects;
    private final String userId;

    private final ExecutorService saving = Executors.newVirtualThreadPerTaskExecutor();

    private final Set<CompletableFuture<Void>> unfinished = ConcurrentHashMap.newKeySet();

    @Autowired
    public Traces(TraceObjects objects, OttoProperties properties) {
        this(objects, properties.userId());
    }

    public Traces(TraceObjects objects, String userId) {
        this.objects = objects;
        this.userId = userId;
    }

    /** Starts saving how one model call went, and returns at once. */
    public void save(ModelCall call) {
        CompletableFuture<Void> save = CompletableFuture.runAsync(() -> write(call), saving);
        unfinished.add(save);
        save.whenComplete((_, failure) -> {
            unfinished.remove(save);
            if (failure != null) {
                log.warn("Could not save how a model call went", failure);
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

    private void write(ModelCall call) {
        LocalDate day = LocalDate.ofInstant(call.startedAt(), ZoneOffset.UTC);
        String key = "%s%s/%s-%03d.json".formatted(
                TraceKeys.userPrefix(TraceKeys.CALLS, userId), day, call.traceId(), call.order());
        try {
            objects.put(key, OttoJson.MAPPER.writeValueAsBytes(call));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot write a model call as JSON", e);
        }
    }
}
