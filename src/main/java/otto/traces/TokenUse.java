package otto.traces;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * The tokens one model call used, counted the same way for every
 * provider. Each count is null when the provider reported none.
 *
 * @param input every input token, the cached ones included
 * @param cacheRead the input tokens read from the provider's cache
 * @param cacheWrite the input tokens written to it
 * @param output every output token, the model's thinking included
 * @param asReported the provider's own counts, as they came
 */
public record TokenUse(
        @JsonProperty("gen_ai.usage.input_tokens") Long input,
        @JsonProperty("gen_ai.usage.cache_read.input_tokens") Long cacheRead,
        @JsonProperty("gen_ai.usage.cache_write.input_tokens") Long cacheWrite,
        @JsonProperty("gen_ai.usage.output_tokens") Long output,
        @JsonProperty("otto.usage.as_reported") JsonNode asReported) {

    /** What a call that brought no counts back used. */
    public static final TokenUse UNKNOWN = new TokenUse(null, null, null, null, null);
}
