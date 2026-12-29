package otto.report;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import otto.storage.OttoJson;
import otto.traces.CallEnding;
import otto.traces.ModelCall;
import otto.traces.NoAnswer;
import otto.traces.SavedTraces;
import otto.traces.TokenUse;
import otto.traces.ToolRun;
import otto.traces.Unhelpful;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PromptReportTest {

    private static final Instant START = Instant.parse("2026-12-29T18:00:00Z");

    @TempDir
    private Path dir;

    private final List<ModelCall> calls = new ArrayList<>();

    private void call(String trace, String prompt, String version, int attempt,
            CallEnding ending, long millis, String cost, List<String> failed,
            ToolRun... tools) {
        calls.add(new ModelCall(trace, 1, START, null, prompt, version, "dev", "openai",
                "gpt-5.6-luna", "gpt-5.6-luna", "none", List.of("stop"),
                new TokenUse(100L, 40L, null, 10L, null),
                cost == null ? null : new BigDecimal(cost), LocalDate.parse("2026-12-01"),
                millis, attempt, ending,
                ending == CallEnding.NO_USABLE_ANSWER
                        ? failed.isEmpty() ? NoAnswer.TIMEOUT : NoAnswer.UNREADABLE : null, failed,
                Arrays.asList(tools)));
    }

    private String report(Unhelpful... marks) {
        return PromptReport.of(new SavedTraces(calls, List.of(), List.of(marks), List.of()));
    }

    @Test
    void checkedAnswersAreCountedByHowTheirFirstTryWent() {
        for (int passed = 0; passed < 18; passed++) {
            call("t" + passed, "lineup-advice", "v1", 1, CallEnding.PASSED, 1000, "0.001",
                    List.of());
        }
        call("a", "lineup-advice", "v1", 1, CallEnding.SENT_BACK, 2000, "0.001",
                List.of("numbers", "readable"));
        call("a", "lineup-advice", "v1", 2, CallEnding.PASSED, 1000, "0.001", List.of());
        call("b", "lineup-advice", "v1", 1, CallEnding.SENT_BACK, 9000, "0.001",
                List.of("numbers"));
        call("b", "lineup-advice", "v1", 2, CallEnding.REJECTED, 1000, null,
                List.of("numbers"));

        assertThat(report()).isEqualTo("""
                lineup-advice, version v1
                  2026-12-29 to 2026-12-29, 22 calls to gpt-5.6-luna
                  Passed first time: 18 of 20, 90% (could be 70% to 97%)
                  Passed after a correction: 1 of 20, 5% (could be 1% to 24%)
                  Rejected: 1 of 20, 5% (could be 1% to 24%)
                  Most failed checks: numbers 3, readable 1
                  Time for one call: median 1.0 s, slowest 9.0 s
                  Cost: $0.02100 in all, $0.00111 for each of 19 answers, retries included \
                (1 calls have no known cost)
                  Input tokens read from cache: 880 of 2200, 40%
                """);
    }

    @Test
    void chatIsCountedByItsToolsAndTheAnswersThatDidNotHelp() {
        call("a", "chat", "v1", 1, CallEnding.CALLED_TOOLS, 1000, "0.001", List.of(),
                new ToolRun("get_roster", 5, ToolRun.Result.OK),
                new ToolRun("get_player_news", 5, ToolRun.Result.FAILED));
        call("a", "chat", "v1", 1, CallEnding.ANSWERED, 1000, "0.001", List.of());
        call("b", "chat", "v1", 1, CallEnding.CALLED_TOOLS, 1000, "0.001", List.of(),
                new ToolRun("get_player_news", 5, ToolRun.Result.UNAVAILABLE));
        call("b", "chat", "v1", 1, CallEnding.NO_USABLE_ANSWER, 1000, "0", List.of());

        assertThat(report(new Unhelpful("a", "1", START),
                new Unhelpful("a", "1", START.plusSeconds(90_000)),
                new Unhelpful("a", "2", START), new Unhelpful("other", null, START)))
                .contains("Nothing usable came back: 1 of 4, 25%: openai timeout 1",
                        "Tool calls: 1.5 for each of 2 questions",
                        "Tools that failed: 1 of 3, 33%: get_player_news 1",
                        "Tools that said they can't answer: 1 of 3, 33%: get_player_news 1",
                        "Marked not helpful: 2 (traces a)")
                .doesNotContain("Passed first time");
    }

    @Test
    void aFirstAnswerNobodyCouldReadCountsAgainstThePrompt() {
        call("a", "lineup-advice", "v1", 1, CallEnding.PASSED, 1000, "0.001", List.of());
        call("b", "lineup-advice", "v1", 1, CallEnding.NO_USABLE_ANSWER, 1000, "0.001",
                List.of("readable"));

        assertThat(report()).contains("Passed first time: 1 of 2, 50%");
    }

    @Test
    void aMarkCountsOnlyForThePromptThatWroteTheAnswer() {
        call("a", "chat-brief-no-league", "v1", 1, CallEnding.CALLED_TOOLS, 1000, "0.001",
                List.of());
        call("a", "chat-brief", "v1", 1, CallEnding.ANSWERED, 1000, "0.001", List.of());

        assertThat(report(new Unhelpful("a", "1", START)).split("\n\n")).satisfiesExactly(
                brief -> assertThat(brief).contains("Marked not helpful: 1 (traces a)"),
                noLeague -> assertThat(noLeague).doesNotContain("Marked not helpful"));
    }

    @Test
    void eachPromptVersionHasItsOwnSection() {
        call("a", "waiver-board", "v2", 1, CallEnding.PASSED, 1000, "0.001", List.of());
        call("b", "waiver-board", "v1", 1, CallEnding.PASSED, 1000, "0.001", List.of());
        call("c", "alert-wording", "v1", 1, CallEnding.ANSWERED, 1000, "0.001", List.of());

        assertThat(report().lines().filter(line -> !line.startsWith("  ") && !line.isEmpty()))
                .containsExactly("alert-wording, version v1", "waiver-board, version v1",
                        "waiver-board, version v2");
    }

    @Test
    void tracesAreReadFromAFolderAndADamagedOneIsLeftOutAndNamed() throws IOException {
        call("a", "chat", "v1", 1, CallEnding.ANSWERED, 1000, "0.001", List.of());
        Path day = Files.createDirectories(dir.resolve("calls/user=1/2026-12-29"));
        OttoJson.MAPPER.writeValue(day.resolve("a-001.json").toFile(), calls.getFirst());
        Files.writeString(day.resolve("b-001.json"), "{");

        assertThat(PromptReport.of(SavedTraces.in(dir)))
                .contains("chat, version v1", "Left out 1 files that hold no trace", "b-001.json");
        assertThatThrownBy(() -> SavedTraces.in(dir.resolve("nowhere")))
                .isInstanceOf(IOException.class).hasMessageContaining("nowhere");
    }
}
