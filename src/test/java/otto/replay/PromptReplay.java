package otto.replay;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.openai.OpenAiChatOptions;

/**
 * Asks for each saved answer again, once under the instructions it was
 * saved with and once under today's, with each model setting asked for.
 * Every answer is a first try: nothing is sent back for a correction,
 * so a failed check shows.
 */
final class PromptReplay {

    private PromptReplay() {
    }

    /** One OpenAI model at one reasoning level, such as {@code gpt-5.6-luna} at {@code low}. */
    record Setting(String model, String reasoningLevel) {

        /**
         * Reads settings written as {@code model:level}, with commas
         * between them.
         */
        static List<Setting> parse(String settings) {
            return List.of(settings.split(",")).stream().map(setting -> {
                String[] parts = setting.strip().split(":");
                if (parts.length != 2) {
                    throw new IllegalArgumentException(
                            "Write each model as model:level, not " + setting);
                }
                return new Setting(parts[0], parts[1]);
            }).toList();
        }
    }

    /**
     * One answer to compare.
     *
     * @param prompt which instructions wrote it
     * @param failures what the code's checks found wrong; empty when it
     *        passed or when no check judges it
     */
    record Answer(Prompt prompt, Setting setting, String reply, List<String> failures,
            long millis, long inputTokens, long outputTokens) {
    }

    enum Prompt {
        SAVED, CURRENT, UNCHANGED
    }

    record Compared(ReplayCase replayed, List<Answer> answers) {
    }

    /** Returns how many model calls {@link #run} would make. */
    static int calls(List<ReplayCase> cases, List<Setting> settings) {
        return cases.stream().mapToInt(replayed -> prompts(replayed).size()).sum()
                * settings.size();
    }

    static List<Compared> run(ChatClient chat, List<ReplayCase> cases, List<Setting> settings) {
        List<Compared> compared = new ArrayList<>();
        for (ReplayCase replayed : cases) {
            List<Answer> answers = new ArrayList<>();
            for (Setting setting : settings) {
                for (Prompt prompt : prompts(replayed)) {
                    answers.add(ask(chat, replayed, prompt, setting));
                }
            }
            compared.add(new Compared(replayed, answers));
        }
        return compared;
    }

    private static List<Prompt> prompts(ReplayCase replayed) {
        return replayed.savedInstructions().equals(replayed.currentInstructions())
                ? List.of(Prompt.UNCHANGED) : List.of(Prompt.SAVED, Prompt.CURRENT);
    }

    private static Answer ask(ChatClient chat, ReplayCase replayed, Prompt prompt,
            Setting setting) {
        String instructions = prompt == Prompt.SAVED ? replayed.savedInstructions()
                : replayed.currentInstructions();
        long started = System.nanoTime();
        try {
            ChatResponse response = chat.prompt().system(instructions)
                    .messages(replayed.messages())
                    .options(OpenAiChatOptions.builder().model(setting.model())
                            .reasoningEffort(setting.reasoningLevel()))
                    .call().chatResponse();
            String reply = Objects.requireNonNullElse(
                    response.getResult().getOutput().getText(), "");
            Usage usage = response.getMetadata().getUsage();
            return new Answer(prompt, setting, reply,
                    replayed.checks().map(checks -> checks.apply(reply)).orElse(List.of()),
                    millisSince(started), usage.getPromptTokens(), usage.getCompletionTokens());
        } catch (RuntimeException e) {
            // The answers already paid for still reach the sheet.
            return new Answer(prompt, setting, "", List.of("No answer came back: " + e.getMessage()),
                    millisSince(started), 0, 0);
        }
    }

    private static long millisSince(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }
}
