package otto.traces;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * What was said in one chat answer, kept so the same case can be run
 * against another prompt. Its trace id finds the {@link ModelCall}s.
 *
 * @param leagueId the league it was answered for; null when none was
 *        chosen
 * @param messages everything the model was sent, in order: the
 *        instructions, the recent conversation, the question, and each
 *        round of tool calls with what the tools returned
 * @param reply what the user was sent; null when no model answered
 * @param replyFromTool true when a tool's checked answer was the reply,
 *        so no model wrote it from these messages
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ChatText(String traceId, Instant at, String leagueId, PromptId prompt,
        List<Said> messages, String reply, boolean replyFromTool) {

    public ChatText {
        messages = List.copyOf(messages);
    }

    /** One message of the conversation. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Said(Role role, String text, List<ToolCall> toolCalls,
            List<ToolResult> toolResults) {

        public Said {
            toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
            toolResults = toolResults == null ? List.of() : List.copyOf(toolResults);
        }

        /** Who a message is from. */
        public enum Role {
            SYSTEM, USER, ASSISTANT, TOOL
        }
    }

    /** A tool the model asked for. */
    public record ToolCall(String id, String name, String arguments) {
    }

    /** What a tool returned to the model. */
    public record ToolResult(String id, String name, String result) {
    }
}
