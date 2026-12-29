package otto.traces;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

/**
 * How one model call went. It holds no prompt, reply or chat text: a
 * failed check is kept as its code and a tool as its name.
 *
 * <p>Field names follow OpenTelemetry's names for AI calls, here and
 * in {@link TokenUse}. Fields with no such name start with
 * {@code otto.}.
 *
 * @param order the call's number in its trace, from 1
 * @param runId the run whose Decision Record holds the call's full
 *        text; null for a call that belongs to no run. A run that ends
 *        with nothing to record, such as a board left for a later
 *        Check, has no record
 * @param responseModel the model that answered, as the provider names
 *        it; null when nothing came back
 * @param costUsd worked out from {@code usage}; null when the counts or
 *        the model's price are unknown
 * @param pricesFrom the day the prices used took effect
 * @param attempt 1 for a first answer, 2 for its correction
 * @param reason why nothing usable came back; null otherwise
 * @param failedChecks the code of each check the answer failed
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModelCall(
        @JsonProperty("otto.trace.id") String traceId,
        @JsonProperty("otto.call.order") int order,
        @JsonProperty("otto.call.started_at") Instant startedAt,
        @JsonProperty("otto.decision_record.run_id") String runId,
        @JsonProperty("gen_ai.prompt.name") String prompt,
        @JsonProperty("gen_ai.prompt.version") String promptVersion,
        @JsonProperty("service.version") String appVersion,
        @JsonProperty("gen_ai.provider.name") String provider,
        @JsonProperty("gen_ai.request.model") String requestModel,
        @JsonProperty("gen_ai.response.model") String responseModel,
        @JsonProperty("gen_ai.request.reasoning.level") String reasoningLevel,
        @JsonProperty("gen_ai.response.finish_reasons") List<String> finishReasons,
        @JsonUnwrapped TokenUse usage,
        @JsonProperty("otto.cost.usd") BigDecimal costUsd,
        @JsonProperty("otto.cost.prices_from") LocalDate pricesFrom,
        @JsonProperty("otto.call.duration_ms") long durationMs,
        @JsonProperty("otto.call.attempt") int attempt,
        @JsonProperty("otto.call.ending") CallEnding ending,
        @JsonProperty("otto.call.reason") NoAnswer reason,
        @JsonProperty("otto.call.failed_checks") List<String> failedChecks,
        @JsonProperty("otto.call.tools") List<ToolRun> tools) {

    public ModelCall {
        finishReasons = List.copyOf(finishReasons);
        failedChecks = List.copyOf(failedChecks);
        tools = List.copyOf(tools);
    }
}
