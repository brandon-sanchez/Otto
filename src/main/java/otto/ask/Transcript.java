package otto.ask;

import java.util.List;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;

import otto.traces.ChatText;

/**
 * The messages most recently sent to the model in one Ask. A provider
 * that starts over replaces them.
 */
final class Transcript {

    private List<Message> messages = List.of();

    void sent(List<Message> conversation) {
        messages = conversation;
    }

    List<ChatText.Said> said() {
        return messages.stream().map(Transcript::said).toList();
    }

    private static ChatText.Said said(Message message) {
        List<ChatText.ToolCall> calls = message instanceof AssistantMessage assistant
                ? assistant.getToolCalls().stream()
                        .map(call -> new ChatText.ToolCall(call.id(), call.name(),
                                call.arguments()))
                        .toList()
                : List.of();
        List<ChatText.ToolResult> results = message instanceof ToolResponseMessage tool
                ? tool.getResponses().stream()
                        .map(response -> new ChatText.ToolResult(response.id(), response.name(),
                                response.responseData()))
                        .toList()
                : List.of();
        return new ChatText.Said(
                ChatText.Said.Role.valueOf(message.getMessageType().name()),
                message.getText(), calls, results);
    }
}
