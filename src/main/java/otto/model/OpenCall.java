package otto.model;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatResponse;

import otto.records.Versions;
import otto.traces.CallEnding;
import otto.traces.ModelCall;
import otto.traces.NoAnswer;
import otto.traces.PromptId;
import otto.traces.TokenUse;
import otto.traces.ToolRun;
import otto.traces.Trace;
import otto.traces.Traces;

/**
 * One model call and the record it leaves. {@link ModelChain.Turn#ask}
 * makes the call and hands this back with the response, and the caller
 * says how it ended once it has judged the response. Only the first
 * ending counts, and a call nobody ends is ended by its turn, so every
 * call leaves exactly one record.
 */
public final class OpenCall {

    private static final Logger log = LoggerFactory.getLogger(OpenCall.class);

    private final Traces traces;
    private final Trace trace;
    private final int order;
    private final ChatProvider provider;
    private final PromptId prompt;
    private final String runId;
    private final int attempt;
    private final Instant startedAt;

    private Duration took = Duration.ZERO;
    private ChatResponse response;
    private boolean ended;

    OpenCall(Traces traces, Trace trace, ChatProvider provider, PromptId prompt, String runId,
            int attempt, Instant startedAt) {
        this.traces = traces;
        this.trace = trace;
        this.order = trace.nextCall();
        this.provider = provider;
        this.prompt = prompt;
        this.runId = runId;
        this.attempt = attempt;
        this.startedAt = startedAt;
    }

    void run(Supplier<ChatResponse> call) {
        long started = System.nanoTime();
        try {
            response = call.get();
        } catch (RuntimeException e) {
            took = Duration.ofNanos(System.nanoTime() - started);
            unusable(e instanceof ModelChain.ModelTimeout ? NoAnswer.TIMEOUT : NoAnswer.UNREACHABLE);
            throw e;
        }
        took = Duration.ofNanos(System.nanoTime() - started);
    }

    /** Returns what the provider sent back, or null when it sent nothing. */
    public ChatResponse response() {
        return response;
    }

    /** Returns the text the model wrote, or null when it wrote none. */
    public String text() {
        return response == null || response.getResult() == null ? null
                : response.getResult().getOutput().getText();
    }

    /** Ends the call with nothing usable. */
    public void unusable(NoAnswer reason) {
        end(CallEnding.NO_USABLE_ANSWER, reason, List.of(), List.of());
    }

    /**
     * Ends the call with an answer the checks judged.
     *
     * @param failedChecks the code of each check it failed
     */
    public void judged(CallEnding ending, List<String> failedChecks) {
        end(ending, null, failedChecks, List.of());
    }

    /** Ends the call with a reply that could not be read as an answer. */
    public void unreadable(List<String> failedChecks) {
        end(CallEnding.NO_USABLE_ANSWER, NoAnswer.UNREADABLE, failedChecks, List.of());
    }

    /** Ends the call with text that no check judges. */
    public void answered() {
        end(CallEnding.ANSWERED, null, List.of(), List.of());
    }

    /** Ends the call with the tools the model asked for and how each went. */
    public void calledTools(CallEnding ending, List<ToolRun> tools) {
        end(ending, null, List.of(), tools);
    }

    void endIfOpen() {
        unusable(NoAnswer.ERROR);
    }

    private void end(CallEnding ending, NoAnswer reason, List<String> failedChecks,
            List<ToolRun> tools) {
        if (ended) {
            return;
        }
        ended = true;
        try {
            traces.save(record(ending, reason, failedChecks, tools));
        } catch (RuntimeException e) {
            log.warn("Could not record how a model call went", e);
        }
    }

    private ModelCall record(CallEnding ending, NoAnswer reason, List<String> failedChecks,
            List<ToolRun> tools) {
        TokenUse usage = response == null ? TokenUse.UNKNOWN
                : ReportedUsage.read(provider.name(), response.getMetadata().getUsage());
        Optional<ModelPrices.Cost> cost = ModelPrices.cost(provider.model(),
                LocalDate.ofInstant(startedAt, ZoneOffset.UTC), usage);
        return new ModelCall(trace.id(), order, startedAt, runId, prompt.name(),
                prompt.version(), Versions.thisBuild(), provider.name(),
                provider.model(), response == null ? null : response.getMetadata().getModel(),
                provider.reasoningLevel(), finishReasons(), usage,
                cost.map(ModelPrices.Cost::usd).orElse(null),
                cost.map(ModelPrices.Cost::pricesFrom).orElse(null), took.toMillis(), attempt,
                ending, reason, failedChecks, tools);
    }

    private List<String> finishReasons() {
        return response == null ? List.of() : response.getResults().stream()
                .map(generation -> generation.getMetadata().getFinishReason())
                .filter(finish -> finish != null && !finish.isBlank())
                .toList();
    }
}
