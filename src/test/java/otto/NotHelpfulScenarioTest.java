package otto;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.TwoLeagues;
import otto.harness.WireSeamTest;
import otto.storage.OttoJson;
import otto.webhook.TelegramWebhook;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

/** One tap under a chat answer marks that answer as one that did not help. */
class NotHelpfulScenarioTest extends WireSeamTest {

    @Autowired
    private TelegramWebhook webhook;

    @Autowired
    private CheckRunner checkRunner;

    @BeforeEach
    void aHealthyLeague() {
        SleeperStubs.healthyInSeason(sleeper);
        OutboundStubs.telegramOk(telegram);
    }

    private void ask(String question) {
        webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage(question));
    }

    private void tap(String callbackData) {
        webhook.handle(WEBHOOK_SECRET, OutboundStubs.callbackTap(callbackData));
    }

    private static List<JsonNode> sent(String method) throws IOException {
        List<JsonNode> bodies = new ArrayList<>();
        for (LoggedRequest request : telegram.findAll(
                postRequestedFor(urlPathMatching(".*/" + method)))) {
            bodies.add(OttoJson.MAPPER.readTree(request.getBodyAsString()));
        }
        return bodies;
    }

    private static JsonNode buttonUnder(JsonNode message) {
        return message.path("reply_markup").path("inline_keyboard").path(0).path(0);
    }

    @Test
    void aTapMarksTheAnswerItSitsUnder() throws IOException {
        OutboundStubs.llmPhrases(llm, "Start Jacobs.");
        ask("Who should I start?");
        JsonNode button = buttonUnder(sent("sendMessage").getLast());
        assertThat(button.path("text").asText()).isEqualTo("Not helpful");

        tap(button.path("callback_data").asText());
        tap(button.path("callback_data").asText());

        assertThat(sent("answerCallbackQuery").getLast().path("text").asText())
                .isEqualTo("Thanks. I marked that answer as not helpful.");
        assertThat(savedTraces().unhelpful()).singleElement().satisfies(mark -> {
            assertThat(mark.traceId()).isEqualTo(modelCalls().getFirst().traceId());
            assertThat(mark.at()).isEqualTo(clock.instant());
        });
    }

    @Test
    void eachLeaguesAnswerIsMarkedOnItsOwn() throws IOException {
        TwoLeagues.healthyInSeason(sleeper);
        checkRunner.runCheck();
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_league_settings", "{}", "Start Jacobs.");
        ask("Who should I start in all my leagues?");
        List<JsonNode> replies = sent("sendMessage").stream()
                .filter(message -> message.path("text").asText().endsWith("Start Jacobs."))
                .toList();
        assertThat(replies).hasSize(2);

        tap(buttonUnder(replies.getLast()).path("callback_data").asText());

        assertThat(savedTraces().unhelpful()).singleElement().satisfies(mark ->
                assertThat(chatTexts()).filteredOn(saved ->
                        mark.leagueId().equals(saved.leagueId())).hasSize(1));
    }

    @Test
    void wordsNoModelWroteHaveNoButton() throws IOException {
        OutboundStubs.llmRefuses(llm);
        ask("Who should I start?");
        ask("/savechats");

        assertThat(sent("sendMessage")).hasSize(2)
                .allSatisfy(message -> assertThat(message.has("reply_markup")).isFalse());
    }
}
