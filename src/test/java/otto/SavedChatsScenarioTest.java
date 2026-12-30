package otto;

import java.io.IOException;
import java.util.List;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.storage.OttoJson;
import otto.traces.ChatText;
import otto.traces.ChatText.Said.Role;
import otto.webhook.TelegramWebhook;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

/** What is said in chat is saved so prompts can be improved, until the user turns that off. */
class SavedChatsScenarioTest extends WireSeamTest {

    @Autowired
    private TelegramWebhook webhook;

    @BeforeEach
    void aHealthyLeague() {
        SleeperStubs.healthyInSeason(sleeper);
        OutboundStubs.telegramOk(telegram);
    }

    private void ask(String question) {
        webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage(question));
    }

    @Test
    void aSavedAnswerHoldsEverythingTheModelWasSentAndTheReply() {
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_player_news",
                "{\"player\":\"Zebediah Quux\"}", "No news on him.");

        ask("Any news on Zebediah Quux?");

        ChatText saved = chatTexts().getFirst();
        assertThat(chatTexts()).hasSize(1);
        assertThat(saved.traceId()).isEqualTo(modelCalls().getFirst().traceId());
        assertThat(saved.prompt().version()).isEqualTo(modelCalls().getFirst().promptVersion());
        assertThat(saved.leagueId()).isNotBlank();
        assertThat(saved.reply()).isEqualTo("No news on him.");
        List<ChatText.Said> messages = saved.messages();
        assertThat(messages).extracting(ChatText.Said::role)
                .containsExactly(Role.SYSTEM, Role.USER, Role.ASSISTANT, Role.TOOL);
        assertThat(messages.get(1).text()).contains("Any news on Zebediah Quux?");
        assertThat(messages.get(2).toolCalls()).singleElement().satisfies(call -> {
            assertThat(call.name()).isEqualTo("get_player_news");
            assertThat(call.arguments()).contains("Zebediah Quux");
        });
        assertThat(messages.get(3).toolResults()).singleElement()
                .satisfies(result -> assertThat(result.result()).isNotBlank());
    }

    @Test
    void aQuestionNoModelAnsweredIsSavedWithoutAReply() {
        OutboundStubs.llmRefuses(llm);

        ask("Who should I start?");

        assertThat(chatTexts()).singleElement().satisfies(saved -> {
            assertThat(saved.reply()).isNull();
            assertThat(saved.messages()).last().extracting(ChatText.Said::text).asString()
                    .contains("Who should I start?");
        });
    }

    @Test
    void credentialsAreTakenOutBeforeSaving() {
        OutboundStubs.llmPhrases(llm, "Keep test-bot-token secret.");

        ask("Is test-llm-key a key?");

        assertThat(chatTexts()).hasSize(1);
        assertThat(savedTraces().textUnder("chat-text/"))
                .doesNotContain("test-llm-key", "test-bot-token");
    }

    @Test
    void turningItOffStopsSavingUntilItIsTurnedBackOn() {
        OutboundStubs.llmPhrases(llm, "Sure.");

        ask("/savechats off");
        ask("Are you there?");
        assertThat(chatTexts()).isEmpty();
        assertThat(modelCalls()).hasSize(1);

        ask("/savechats on");
        ask("Are you there now?");
        assertThat(chatTexts()).hasSize(1);
    }

    @Test
    void askingForTheSettingShowsItAndHowToChangeItWithoutAModel()
            throws IOException {
        ask("/savechats");
        assertThat(lastReply()).contains("I save our chats for 30 days", "/savechats off",
                "/deleteaccount");

        ask("/savechats off");
        assertThat(lastReply()).contains("I don't save our chats", "/savechats on");
        ask("/savechats");
        assertThat(lastReply()).contains("I don't save our chats");
        assertThat(modelCalls()).isEmpty();
    }

    private static String lastReply() throws IOException {
        LoggedRequest sent = telegram.findAll(postRequestedFor(urlPathMatching(".*/sendMessage")))
                .getLast();
        return OttoJson.MAPPER.readTree(sent.getBodyAsString()).path("text").asText();
    }
}
