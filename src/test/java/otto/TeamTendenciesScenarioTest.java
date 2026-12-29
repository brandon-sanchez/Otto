package otto;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

/** The Chargers at Seattle, week 4 of 2026: every play as nflverse and FTN published it. */
class TeamTendenciesScenarioTest extends WireSeamTest {

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private TelegramWebhook webhook;

    @BeforeEach
    void chargersAtSeattlePublished() {
        SleeperStubs.healthyInSeason(sleeper);
        NflverseStubs.chargersUsage(nflverse);
        OutboundStubs.telegramOk(telegram);
    }

    private void ask(String question, String arguments) {
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_team_usage", arguments, "Here you go.");
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage(question)))
                .isEqualTo(WebhookResult.OK);
    }

    private static void theUserReads(String... lines) {
        var sent = postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH));
        for (String line : lines) {
            sent = sent.withRequestBody(containing(line));
        }
        telegram.verify(1, sent);
    }

    @Test
    void howOftenADefenseBlitzesIsAnsweredWithItsRankInCodesOwnWords() {
        feeds.updateIfDue();

        ask("how often do the Seahawks blitz?",
                "{\"team\":\"Seahawks\",\"topic\":\"defensive_front\"}");

        theUserReads("<b>SEA defensive front</b> (week 4 of 2026)",
                "🔴 Blitz rate: <b>2nd</b> of 2 (24%, on 41 dropbacks)",
                "🔴 Sack rate: <b>2nd</b> of 2 (10%, on 41 dropbacks)",
                "🔴 Quarterback hit or sacked: <b>2nd</b> of 2 (24%, on 41 dropbacks)",
                "🔴 Runs stuffed for no gain or a loss: <b>2nd</b> of 2 (18%, on 28 carries)",
                "🔴 Line yards allowed per carry: <b>1st</b> of 2 (2.6, on 28 carries)",
                "🔴 Share of runs with 8 or more in the box: <b>2nd</b> of 2 (0%, on 27 carries)",
                "Pass rushers per dropback: <b>4.4</b> (league 4.5)");
        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH)));
    }

    @Test
    void howGoodAnOffensiveLineIsLeavesOutTheSacksItsQuarterbackCaused() {
        feeds.updateIfDue();

        ask("how good is the Chargers' offensive line?",
                "{\"team\":\"Chargers\",\"topic\":\"offensive_line\"}");

        theUserReads("<b>LAC offensive line</b> (week 4 of 2026)",
                "Sack rate allowed: <b>1st</b> of 2 (0%, on 41 dropbacks)",
                "Quarterback hit or sacked: <b>1st</b> of 2 (24%, on 41 dropbacks)",
                "Runs stuffed for no gain or a loss: <b>1st</b> of 2 (18%, on 28 carries)",
                "Line yards per carry: <b>2nd</b> of 2 (2.6, on 28 carries)",
                "Hit or sacked by four rushers or fewer: <b>19%</b> of 31 dropbacks (league 21%)",
                "Line yards by side: left <b>2.5</b>, middle <b>1.9</b>, right <b>3.4</b>",
                "leaves out 4 sacks charted as the quarterback's fault");
        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH)));
    }

    @Test
    void anOffensiveLineIsStillRankedWithoutFtnsCharting() {
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.FTN_RELEASE_PATH))
                .willReturn(aResponse().withStatus(503)));
        feeds.updateIfDue();

        ask("how good is the Chargers' offensive line?",
                "{\"team\":\"LAC\",\"topic\":\"offensive_line\"}");

        theUserReads("Sack rate allowed: <b>1st</b> of 2 (10%, on 41 dropbacks)",
                "Otto has no charting stored for them yet");
    }

    @Test
    void whatAnOffenseLikesToRunIsSetBesideTheLeague() {
        feeds.updateIfDue();

        ask("do the Chargers use much play action?",
                "{\"team\":\"LAC\",\"topic\":\"play_calling\"}");

        theUserReads("<b>LAC play calling</b> (week 4 of 2026)",
                "Motion: <b>56%</b> of 68 plays (league 54%)",
                "Shotgun: <b>56%</b> of 68 plays (league 52%)",
                "Under center: <b>35%</b> of 68 plays (league 43%)",
                "Run-pass options: <b>7%</b> of 68 plays (league 7%)",
                "Play action: <b>29%</b> of 41 dropbacks (league 31%)");
    }

    @Test
    void aTeamFtnHasNotChartedIsSaidToBeUnknownNotZero() {
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.FTN_RELEASE_PATH))
                .willReturn(aResponse().withStatus(503)));
        feeds.updateIfDue();

        ask("do the Chargers use much play action?",
                "{\"team\":\"LAC\",\"topic\":\"play_calling\"}");

        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("FTN has not charted a game for LAC")));
    }
}
