package otto.replay;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;

import otto.advice.RecordedForms;
import otto.ask.AskService;
import otto.harness.RecordedAdvice;
import otto.records.DecisionRecord;
import otto.storage.OttoJson;
import otto.traces.ChatText;
import otto.traces.ChatText.Said.Role;

/**
 * One saved answer, ready to be asked for again: a Decision Record's
 * advice or a saved chat answer.
 *
 * @param asked what the user or the run asked, for the reader
 * @param savedInstructions the instructions the saved answer was
 *        written under
 * @param currentInstructions what the code has for it now
 * @param messages what the model is sent after its instructions, the
 *        same under both; for chat, the saved tool results are part of it
 * @param checks returns what the code finds wrong with a reply, empty
 *        for a reply that passes; the case itself has none when code
 *        judges no such reply
 */
record ReplayCase(String name, String asked, String savedInstructions,
        String currentInstructions, List<Message> messages,
        Optional<Function<String, List<String>>> checks) {

    /**
     * The cases that could be read and why each other file was left out.
     */
    record Found(List<ReplayCase> cases, List<String> leftOut) {
    }

    /**
     * Reads a file, or every JSON file under a folder.
     *
     * @throws IOException when nothing is at the path
     */
    static Found in(Path path, List<RecordedForms> writers) throws IOException {
        List<Path> files;
        try (Stream<Path> found = Files.walk(path)) {
            files = found.filter(file -> file.toString().endsWith(".json")).sorted().toList();
        }
        List<ReplayCase> cases = new ArrayList<>();
        List<String> leftOut = new ArrayList<>();
        for (Path file : files) {
            try {
                read(file, writers).ifPresentOrElse(cases::add, () -> leftOut.add(
                        file.getFileName() + " holds no answer a model can be asked for again"));
            } catch (IOException | UncheckedIOException | IllegalArgumentException e) {
                leftOut.add(file.getFileName() + " could not be read: " + e.getMessage());
            }
        }
        return new Found(cases, leftOut);
    }

    private static Optional<ReplayCase> read(Path file, List<RecordedForms> writers)
            throws IOException {
        JsonNode json = OttoJson.MAPPER.readTree(file.toFile());
        String name = file.getFileName().toString();
        if (json.has("exchanges")) {
            return RecordedAdvice.of(OttoJson.MAPPER.treeToValue(json, DecisionRecord.class),
                    writers).map(advice -> of(name, advice));
        }
        return json.has("messages")
                ? of(name, OttoJson.MAPPER.treeToValue(json, ChatText.class))
                : Optional.empty();
    }

    private static ReplayCase of(String name, RecordedAdvice advice) {
        return new ReplayCase(name, advice.bundle().task(), advice.instructions(),
                advice.form().instructions(),
                List.of(new UserMessage(advice.record().exchanges().getFirst().request()
                        .path("messages").path(1).path("content").asText())),
                Optional.of(reply -> advice.form().check(advice.bundle(), reply).messages()));
    }

    private static Optional<ReplayCase> of(String name, ChatText chat) {
        if (chat.replyFromTool()) {
            return Optional.empty();
        }
        List<ChatText.Said> said = chat.messages();
        return said.stream().filter(message -> message.role() == Role.USER)
                .reduce((_, last) -> last)
                .map(question -> new ReplayCase(name, question.text(), said.getFirst().text(),
                        AskService.instructions(question.text(), chat.leagueId() != null),
                        said.stream().skip(1).map(ReplayCase::message).toList(),
                        Optional.empty()));
    }

    private static Message message(ChatText.Said said) {
        return switch (said.role()) {
            case SYSTEM -> throw new IllegalArgumentException("Instructions come first and once");
            case USER -> new UserMessage(said.text());
            case ASSISTANT -> AssistantMessage.builder().content(said.text())
                    .toolCalls(said.toolCalls().stream()
                            .map(call -> new AssistantMessage.ToolCall(call.id(), "function",
                                    call.name(), call.arguments()))
                            .toList())
                    .build();
            case TOOL -> ToolResponseMessage.builder()
                    .responses(said.toolResults().stream()
                            .map(result -> new ToolResponseMessage.ToolResponse(result.id(),
                                    result.name(), result.result()))
                            .toList())
                    .build();
        };
    }
}
