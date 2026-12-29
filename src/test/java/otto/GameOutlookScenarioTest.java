package otto;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

class GameOutlookScenarioTest extends WireSeamTest {

    private static final Instant AFTER_THE_THURSDAY_KICKOFF =
            Instant.parse("2026-09-18T00:16:00Z");

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private TelegramWebhook webhook;

    @BeforeEach
    void weekTwoIsAhead() {
        SleeperStubs.healthyInSeason(sleeper);
        NflverseStubs.healthy(nflverse);
        NflverseStubs.stubCsv(nflverse, NflverseStubs.SCHEDULE_PATH,
                "nflverse/games-week-2-ahead.csv");
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        feeds.updateIfDue();
    }

    private void ask(String arguments) {
        checkRunner.runCheck();
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_game_outlook", arguments,
                "Unchecked words.");
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage(
                "which of my games has the highest total?"))).isEqualTo(WebhookResult.OK);
    }

    private static void theUserReads(String text) {
        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing(text.stripTrailing().replace("\n", "\\n"))));
    }

    @Test
    void theUsersGamesAreListedHighestTotalFirst() {
        ask("{}");

        theUserReads("""
                <b>Your games in week 2, highest total first</b>

                <b>Lions at Bills</b>: 54.5 points
                Bills implied for 30, Lions implied for 24.5
                Yours: James Cook

                <b>Commanders at Cowboys</b>: 51.5 points
                Cowboys implied for 27.5, Commanders implied for 24
                Yours: CeeDee Lamb

                <b>Colts at Chiefs</b>: 46.5 points
                Chiefs implied for 26.25, Colts implied for 20.25
                Yours: Patrick Mahomes, Travis Kelce

                <b>Packers at Jets</b>: 44.5 points
                Packers implied for 24, Jets implied for 20.5
                Yours: Jordan Love, Josh Jacobs (bench), Garrett Wilson

                <b>Dolphins at 49ers</b>: 44.5 points
                49ers implied for 28.5, Dolphins implied for 16
                Yours: Christian McCaffrey
                """);
        theUserReads("No total posted: Vikings at Bears\n\nLines as of ");
    }

    @Test
    void aStartedGameIsSetApartAndEveryGameCanBeListed() {
        clock.set(AFTER_THE_THURSDAY_KICKOFF);

        ask("{\"everyGame\":true}");

        theUserReads("<b>NFL games in week 2, highest total first</b>\n\n"
                + "<b>Commanders at Cowboys</b>: 51.5 points");
        theUserReads("Already started: Lions at Bills");
    }
}
