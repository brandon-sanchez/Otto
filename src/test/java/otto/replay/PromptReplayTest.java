package otto.replay;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;

import otto.advice.FriendVoice;
import otto.advice.RecordedForms;
import otto.check.CheckRunner;
import otto.harness.OutboundStubs;
import otto.harness.RecordedAdvice;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.records.DecisionRecord;
import otto.replay.PromptReplay.Answer;
import otto.replay.PromptReplay.Prompt;
import otto.replay.PromptReplay.Setting;
import otto.storage.OttoJson;
import otto.traces.ChatText;
import otto.traces.PromptId;
import otto.webhook.TelegramWebhook;

import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

/** Saved answers are asked for again under two prompts and any settings, and compared. */
class PromptReplayTest extends WireSeamTest {

    private static final List<Setting> TWO_LEVELS =
            Setting.parse("gpt-5.6-luna:none, gpt-5.6-luna:low");

    private static final String GOOD = """
            {"message": "Start Josh Jacobs over James Cook at RB. Josh Jacobs projects 16.5 \
            points in your scoring and James Cook projects 13.0, an edge of 3.5.",
             "move": {"start": "5850", "bench": "8138", "slot": "RB"},
             "players": ["5850", "8138"],
             "claims": [{"text": "Josh Jacobs projects 16.5 points", \
            "evidence": ["projection-5850"]}],
             "comparisons": [{"higher": "5850", "lower": "8138", "basis": "projection"}]}""";

    @TempDir
    private Path cases;

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private TelegramWebhook webhook;

    @Autowired
    private ChatClient.Builder chat;

    @Autowired
    private List<RecordedForms> writers;

    @BeforeEach
    void telegramAnswers() {
        OutboundStubs.telegramOk(telegram);
    }

    private void aSavedLineupAnswer(String savedInstructions) throws IOException {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PROJECTIONS_PATH,
                "sleeper/projections-edge.json", "projections-v1");
        OutboundStubs.llmAdvises(llm, GOOD);
        checkRunner.runCheck();
        DecisionRecord record = storedRecords().getFirst();
        String json = OttoJson.MAPPER.writeValueAsString(record);
        if (savedInstructions != null) {
            String now = RecordedAdvice.of(record, writers).orElseThrow().instructions();
            json = json.replace(OutboundStubs.jsonString(now),
                    OutboundStubs.jsonString(savedInstructions));
        }
        Files.writeString(cases.resolve("run=1.json"), json);
    }

    private List<Answer> replay(List<Setting> settings) throws IOException {
        List<PromptReplay.Compared> compared = PromptReplay.run(chat.build(),
                ReplayCase.in(cases, writers).cases(), settings);
        assertThat(compared).hasSize(1);
        return compared.getFirst().answers();
    }

    @Test
    void aChangedPromptIsComparedWithTheSavedOneAtEachSettingAndCheckedByTheSameRules()
            throws IOException {
        aSavedLineupAnswer(FriendVoice.PERSONA + "The old instructions.");
        llm.resetAll();
        OutboundStubs.llmPhrases(llm, GOOD);
        OutboundStubs.llmAdvisesOn(llm, "The old instructions.", GOOD.replace("16.5", "18.0"));

        List<Answer> answers = replay(TWO_LEVELS);

        assertThat(answers).extracting(Answer::prompt).containsExactly(
                Prompt.SAVED, Prompt.CURRENT, Prompt.SAVED, Prompt.CURRENT);
        assertThat(answers.get(0).failures()).isNotEmpty().allMatch(it -> it.contains("18.0"));
        assertThat(answers.get(1).failures()).isEmpty();
        llm.verify(2, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(matchingJsonPath("$[?(@.reasoning_effort == 'low')]"))
                .withRequestBody(matchingJsonPath("$[?(@.model == 'gpt-5.6-luna')]")));
        assertThat(ReplaySheet.of(List.of(new PromptReplay.Compared(
                ReplayCase.in(cases, writers).cases().getFirst(), answers)), List.of()))
                .contains("Saved prompt", "Current prompt", "Passed every check",
                        "Start Josh Jacobs over James Cook at RB.");
    }

    @Test
    void anUnchangedPromptIsAskedUnderOnce() throws IOException {
        aSavedLineupAnswer(null);

        assertThat(PromptReplay.calls(ReplayCase.in(cases, writers).cases(), TWO_LEVELS))
                .isEqualTo(2);
        assertThat(replay(TWO_LEVELS)).extracting(Answer::prompt)
                .containsExactly(Prompt.UNCHANGED, Prompt.UNCHANGED);
    }

    @Test
    void aSavedChatAnswerIsAskedForAgainFromTheSameToolResults() throws IOException {
        SleeperStubs.healthyInSeason(sleeper);
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_league_settings", "{}", "Six starters.");
        webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("How many do I start?"));
        OttoJson.MAPPER.writeValue(cases.resolve("chat.json").toFile(), chatTexts().getFirst());
        llm.resetAll();
        OutboundStubs.llmPhrases(llm, "You start six.");

        assertThat(replay(Setting.parse("gpt-5.6-luna:none"))).singleElement()
                .satisfies(answer -> {
                    assertThat(answer.prompt()).isEqualTo(Prompt.UNCHANGED);
                    assertThat(answer.reply()).isEqualTo("You start six.");
                });
        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(matchingJsonPath("$.messages[1].content"))
                .withRequestBody(matchingJsonPath("$.messages[2].tool_calls[0].id"))
                .withRequestBody(matchingJsonPath("$.messages[3].tool_call_id")));
    }

    @Test
    void anAnswerThatNeverCameIsShownAsAFailure() throws IOException {
        aSavedLineupAnswer(null);
        llm.resetAll();
        OutboundStubs.llmRefuses(llm);

        assertThat(replay(Setting.parse("gpt-5.6-luna:none"))).singleElement().satisfies(
                answer -> assertThat(answer.failures()).singleElement().asString()
                        .startsWith("No answer came back"));
    }

    @Test
    void aFileThatCannotBeAskedForAgainIsNamed() throws IOException {
        Files.writeString(cases.resolve("damaged.json"), "{");
        Files.writeString(cases.resolve("other.json"), "{}");
        OttoJson.MAPPER.writeValue(cases.resolve("tool-reply.json").toFile(), new ChatText("a",
                TEST_START, null, new PromptId("chat-brief", "v1"), List.of(), "Sent as is.",
                true));

        assertThat(ReplayCase.in(cases, writers).leftOut()).satisfiesExactly(
                damaged -> assertThat(damaged).startsWith("damaged.json could not be read"),
                other -> assertThat(other).startsWith("other.json"),
                toolReply -> assertThat(toolReply).startsWith("tool-reply.json"));
    }
}
