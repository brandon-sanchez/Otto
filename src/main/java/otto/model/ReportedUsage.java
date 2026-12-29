package otto.model;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.google.genai.metadata.GoogleGenAiUsage;

import otto.storage.OttoJson;
import otto.traces.TokenUse;

/**
 * Reads the token counts a provider reported. Claude leaves cached
 * tokens out of its input count and Gemini leaves its thinking out of
 * its output count, so both are added back.
 */
final class ReportedUsage {

    private static final Logger log = LoggerFactory.getLogger(ReportedUsage.class);

    private ReportedUsage() {
    }

    static TokenUse read(String provider, Usage usage) {
        if (usage == null || usage instanceof EmptyUsage) {
            return TokenUse.UNKNOWN;
        }
        long input = usage.getPromptTokens();
        long output = usage.getCompletionTokens();
        if (provider.equals(ModelProviders.ANTHROPIC)) {
            input += count(usage.getCacheReadInputTokens()) + count(usage.getCacheWriteInputTokens());
        }
        if (usage instanceof GoogleGenAiUsage gemini && gemini.getThoughtsTokenCount() != null) {
            output += gemini.getThoughtsTokenCount();
        }
        return new TokenUse(input, usage.getCacheReadInputTokens(),
                usage.getCacheWriteInputTokens(), output, asReported(usage));
    }

    private static JsonNode asReported(Usage usage) {
        try {
            return OttoJson.MAPPER.valueToTree(usage.getNativeUsage());
        } catch (IllegalArgumentException e) {
            log.warn("Cannot keep a provider's own token counts", e);
            return null;
        }
    }

    private static long count(Long tokens) {
        return tokens == null ? 0 : tokens;
    }
}
