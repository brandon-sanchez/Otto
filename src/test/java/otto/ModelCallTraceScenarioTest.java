package otto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import otto.check.CheckRunner;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.traces.CallEnding;
import otto.traces.ModelCall;
import otto.traces.NoAnswer;
import otto.traces.ToolRun;
import otto.webhook.TelegramWebhook;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

/** Every model call leaves one record of how it went, and none of what was said. */
class ModelCallTraceScenarioTest extends WireSeamTest {

    private static final String EDGE_MESSAGE = "Start Josh Jacobs over James Cook at RB. "
            + "Josh Jacobs projects 16.5 points in your scoring and James Cook projects 13.0, "
            + "an edge of 3.5.";

    private static final WireMockServer claude = newStubServer();
    private static final WireMockServer gemini = newStubServer();

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private TelegramWebhook webhook;

    private static WireMockServer newStubServer() {
        WireMockServer server = new WireMockServer(
                WireMockConfiguration.options().dynamicPort().gzipDisabled(true));
        server.start();
        return server;
    }

    @DynamicPropertySource
    static void fallbackProviders(DynamicPropertyRegistry registry) {
        registry.add("otto.models.anthropic.base-url", claude::baseUrl);
        registry.add("otto.models.anthropic.api-key", () -> "test-anthropic-key");
        registry.add("otto.models.anthropic.max-retries", () -> "0");
        registry.add("otto.models.gemini.base-url", gemini::baseUrl);
        registry.add("otto.models.gemini.api-key", () -> "test-gemini-key");
        registry.add("otto.models.gemini.max-retries", () -> "0");
        registry.add("spring.ai.openai.max-retries", () -> "0");
        registry.add("otto.models.budgets.ask.deadline", () -> "PT3S");
        registry.add("otto.models.budgets.ask.reserve", () -> "PT1S");
    }

    @BeforeEach
    void everyProviderIsDownUntilStubbed() {
        claude.resetAll();
        gemini.resetAll();
        OutboundStubs.telegramOk(telegram);
    }

    private static String edgeAnswer(String message) {
        return """
                {
                  "message": %s,
                  "move": {"start": "5850", "bench": "8138", "slot": "RB"},
                  "players": ["5850", "8138"],
                  "claims": [
                    {"text": "Josh Jacobs projects 16.5 points", "evidence": ["projection-5850"]}
                  ],
                  "comparisons": [{"higher": "5850", "lower": "8138", "basis": "projection"}]
                }
                """.formatted(OutboundStubs.jsonString(message));
    }

    private void checkWithAnEdge() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PROJECTIONS_PATH,
                "sleeper/projections-edge.json", "projections-v1");
        checkRunner.runCheck();
    }

    private void ask(String question) {
        webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage(question));
    }

    private static ResponseDefinitionBuilder json(String body) {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                .withBody(body);
    }

    @Test
    void aCorrectedAnswerReadsAsOneStory() {
        OutboundStubs.llmAdvises(llm, edgeAnswer(EDGE_MESSAGE.replace("16.5", "18.0")),
                edgeAnswer(EDGE_MESSAGE));

        checkWithAnEdge();

        List<ModelCall> calls = modelCalls();
        assertThat(calls).extracting(ModelCall::ending)
                .containsExactly(CallEnding.SENT_BACK, CallEnding.PASSED);
        assertThat(calls).extracting(ModelCall::order).containsExactly(1, 2);
        assertThat(calls).extracting(ModelCall::attempt).containsExactly(1, 2);
        assertThat(calls).extracting(ModelCall::traceId).containsOnly(calls.getFirst().traceId());
        assertThat(calls.getFirst().failedChecks()).containsExactly("numbers");
        assertThat(calls.getLast()).satisfies(call -> {
            assertThat(call.failedChecks()).isEmpty();
            assertThat(call.prompt()).isEqualTo("lineup-advice");
            assertThat(call.promptVersion()).hasSize(12);
            assertThat(call.appVersion()).isEqualTo("dev");
            assertThat(call.provider()).isEqualTo("openai");
            assertThat(call.requestModel()).isEqualTo("gpt-5.6-luna");
            assertThat(call.responseModel()).isEqualTo("gpt-5.6-luna");
            assertThat(call.reasoningLevel()).isEqualTo("none");
            assertThat(call.finishReasons()).singleElement().asString()
                    .isEqualToIgnoringCase("stop");
            assertThat(call.startedAt()).isEqualTo(TEST_START);
            assertThat(call.usage().input()).isEqualTo(120);
            assertThat(call.usage().output()).isEqualTo(25);
            assertThat(call.usage().asReported().path("prompt_tokens").asInt()).isEqualTo(120);
        });
    }

    @Test
    void anAnswerThatFailsTwiceIsRejected() {
        OutboundStubs.llmAdvises(llm, edgeAnswer(EDGE_MESSAGE.replace("16.5", "18.0")));

        checkWithAnEdge();

        assertThat(modelCalls()).extracting(ModelCall::ending)
                .containsExactly(CallEnding.SENT_BACK, CallEnding.REJECTED);
    }

    @Test
    void aProviderThatFailsAndTheOneThatAnswersAreOneStory() {
        OutboundStubs.llmRefuses(llm);
        claude.stubFor(post(urlPathMatching("/v1/messages")).willReturn(json("""
                {"id": "msg_test", "type": "message", "role": "assistant",
                 "model": "claude-sonnet-5-5",
                 "content": [{"type": "text", "text": "Your lineup looks set."}],
                 "stop_reason": "end_turn", "stop_sequence": null,
                 "usage": {"input_tokens": 1000, "output_tokens": 100,
                           "cache_read_input_tokens": 3000, "cache_creation_input_tokens": 2000}}
                """)));
        clock.set(Instant.parse("2026-12-30T12:00:00Z"));

        ask("Is my lineup ok?");

        List<ModelCall> calls = modelCalls();
        assertThat(calls).extracting(ModelCall::provider).containsExactly("openai", "anthropic");
        assertThat(calls).extracting(ModelCall::ending)
                .containsExactly(CallEnding.NO_USABLE_ANSWER, CallEnding.ANSWERED);
        assertThat(calls.getFirst().reason()).isEqualTo(NoAnswer.UNREACHABLE);
        assertThat(calls.getFirst().usage().input()).isNull();
        assertThat(calls.getFirst().costUsd()).isNull();
        assertThat(calls.getLast()).satisfies(call -> {
            assertThat(call.prompt()).isEqualTo("chat-brief");
            assertThat(call.reasoningLevel()).isEqualTo("low");
            assertThat(call.usage().input()).as("cached tokens included").isEqualTo(6000);
            assertThat(call.usage().cacheRead()).isEqualTo(3000);
            assertThat(call.usage().cacheWrite()).isEqualTo(2000);
            assertThat(call.usage().asReported().path("input_tokens").asInt()).isEqualTo(1000);
            assertThat(call.costUsd()).isEqualByComparingTo(new BigDecimal("0.0083"));
            assertThat(call.pricesFrom()).isEqualTo(LocalDate.parse("2026-12-29"));
        });
    }

    @Test
    void geminisThinkingCountsAsOutput() {
        OutboundStubs.llmRefuses(llm);
        claude.stubFor(post(urlPathMatching("/v1/messages")).willReturn(aResponse().withStatus(400)));
        gemini.stubFor(post(urlPathMatching(".*:generateContent")).willReturn(json("""
                {"candidates": [{"content": {"role": "model",
                                             "parts": [{"text": "Your lineup looks set."}]},
                                 "finishReason": "STOP", "index": 0}],
                 "usageMetadata": {"promptTokenCount": 1000, "cachedContentTokenCount": 400,
                                   "candidatesTokenCount": 50, "thoughtsTokenCount": 150,
                                   "totalTokenCount": 1200},
                 "modelVersion": "gemini-3.8-flash"}
                """)));

        ask("Is my lineup ok?");

        assertThat(modelCalls().getLast()).satisfies(call -> {
            assertThat(call.provider()).isEqualTo("gemini");
            assertThat(call.usage().input()).isEqualTo(1000);
            assertThat(call.usage().cacheRead()).isEqualTo(400);
            assertThat(call.usage().output()).isEqualTo(200);
            assertThat(call.usage().asReported().path("thoughtsTokenCount").asInt())
                    .isEqualTo(150);
        });
    }

    @Test
    void aCallThatRunsOutOfTimeStillLeavesItsRecord() {
        llm.stubFor(post(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .willReturn(json(OutboundStubs.contentBody("Too late.")).withFixedDelay(20_000)));

        ask("Is my lineup ok?");

        assertThat(modelCalls().getFirst()).satisfies(call -> {
            assertThat(call.provider()).isEqualTo("openai");
            assertThat(call.ending()).isEqualTo(CallEnding.NO_USABLE_ANSWER);
            assertThat(call.reason()).isEqualTo(NoAnswer.TIMEOUT);
            assertThat(call.durationMs()).isGreaterThan(500);
        });
    }

    @Test
    void aChatAnswerNamesTheToolsItUsed() {
        SleeperStubs.healthyInSeason(sleeper);
        OutboundStubs.llmCallsToolsAtOnceThenPhrases(llm, "Here you go.",
                "get_league_settings", "{}", "get_player_news", "{\"player\":\"Nobody Atall\"}");

        ask("What are my settings?");

        List<ModelCall> calls = modelCalls();
        assertThat(calls).extracting(ModelCall::ending)
                .containsExactly(CallEnding.CALLED_TOOLS, CallEnding.ANSWERED);
        assertThat(calls.getFirst().tools()).extracting(ToolRun::name)
                .containsExactly("get_league_settings", "get_player_news");
        assertThat(calls.getFirst().tools()).extracting(ToolRun::result)
                .containsExactly(ToolRun.Result.OK, ToolRun.Result.UNAVAILABLE);
    }

    @Test
    void noRecordHoldsWhatWasSaidOrAnyCredential() {
        SleeperStubs.healthyInSeason(sleeper);
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_player_news",
                "{\"player\":\"Zebediah Quux\"}", "Purple answer about test-bot-token.");

        ask("Tell me about Zebediah Quux and test-llm-key please");
        OutboundStubs.llmAdvises(llm, edgeAnswer(EDGE_MESSAGE.replace("16.5", "18.0")));
        checkWithAnEdge();

        assertThat(modelCalls()).hasSizeGreaterThan(3);
        assertThat(savedTraces().textUnder("calls/")).doesNotContain("Zebediah", "Purple", "please",
                "Jacobs", "18.0", "analyst", "Sleeper", "test-llm-key", "test-bot-token",
                "test-anthropic-key", "test-gemini-key", WEBHOOK_SECRET,
                String.valueOf(USER_CHAT_ID));
    }
}
