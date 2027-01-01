package otto;

import java.time.Instant;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.Contract;
import otto.harness.DraftLeague;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.SleeperStubs.Story;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.storage.OttoJson;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/** Asks about contracts on December 31, 2026. The deals and news are real unless one says so. */
class ContractScenarioTest extends WireSeamTest {

    private static final String FLOWERS = "9997";
    private static final String NACUA = "9493";
    private static final String BROWN = "10229";

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private TelegramWebhook webhook;

    private DraftLeague league;

    @BeforeEach
    void onNewYearsEve() {
        clock.set(Instant.parse("2026-12-31T20:00:00Z"));
        league = new DraftLeague(sleeper, fantasyCalc, nflverse).inSeason(17)
                .pro(2, FLOWERS, "Zay Flowers", "WR", "BAL", 4500, 26.3)
                .pro(1, NACUA, "Puka Nacua", "WR", "LAR", 8000, 25.6)
                .pro(1, BROWN, "Chase Brown", "RB", "CIN", 3500, 26.8);
    }

    private void open(Contract... deals) {
        league.stub();
        NflverseStubs.contracts(nflverse, deals);
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        feeds.updateIfDue();
        checkRunner.runCheck();
    }

    private void news(String player, Story... stories) {
        SleeperStubs.stubStories(sleeper, player, stories);
    }

    private String ask(String tool, ObjectNode arguments) throws Exception {
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.llmCallsToolThenPhrases(llm, tool, arguments.toString(),
                "The model's own words.");
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("What about him?")))
                .isEqualTo(WebhookResult.OK);
        String body = telegram.findAll(postRequestedFor(
                urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))).getLast().getBodyAsString();
        return OttoJson.MAPPER.readTree(body).path("text").asText();
    }

    private String length(String player) throws Exception {
        return ask("get_contract", OttoJson.MAPPER.createObjectNode().put("player", player));
    }

    private static Contract rookie(String player, String position) {
        return Contract.rookie(DraftLeague.gsisId(player), position, 2023, 4);
    }

    private static Contract flowers() {
        return new Contract(DraftLeague.gsisId(FLOWERS), "WR", "Ravens", true, 2026, 4, 54, 2023,
                2031, 0);
    }

    @Test
    void anExtensionSaysWhenItEndsAndWhatHeSigned() throws Exception {
        open(flowers());

        assertThat(length("Zay Flowers")).isEqualTo("""
                <b>Zay Flowers is signed through the 2031-2032 season, making him a free agent in \
                2032.</b>

                He signed a four-year extension with the Ravens this year, with $54 million \
                guaranteed.""");
    }

    @Test
    void aTagReportIsAddedToADealThatIsEnding() throws Exception {
        open(rookie(NACUA, "WR"));
        news(NACUA, tagReport());

        assertThat(length("Puka Nacua")).isEqualTo("""
                <b>Puka Nacua is signed through the 2026-2027 season, making him a free agent in \
                March.</b>

                He's still on his rookie deal.

                The Rams might use the franchise tag to keep him, according to James Palmer.""");
    }

    private static Story tagReport() {
        return new Story("2026-12-04", "Rams Will Consider Placing Franchise Tag on Puka Nacua",
                "The NFL Network's James Palmer reports that the Los Angeles Rams will consider "
                        + "placing the franchise tag on star wide receiver Puka Nacua (knee, toe) "
                        + "for the 2027 season. But the Rams love Nacua and have \"seen a ton of "
                        + "growth\" from him this season.");
    }

    @Test
    void aPlayerHisTeamCanKeepIsNotCalledAFreeAgent() throws Exception {
        open(Contract.rookie(DraftLeague.gsisId(BROWN), "RB", 2024, 3));

        assertThat(length("Chase Brown")).isEqualTo("""
                <b>Chase Brown is signed through the 2026-2027 season.</b>

                The Bengals can still keep him after that if they want to, because he won't have \
                played long enough to leave on his own.

                He's still on his rookie deal.""");
    }

    @Test
    void aFifthYearIsExplained() throws Exception {
        open(rookie(NACUA, "WR").paidThrough(2027));

        assertThat(length("Puka Nacua")).endsWith(
                "He's still on his rookie deal, and his team added an extra year to it.");
    }

    @Test
    void aTradedPlayersOldTeamIsNotNamed() throws Exception {
        open(Contract.signed(DraftLeague.gsisId(BROWN), "RB", 2025, 3, 12).traded());

        assertThat(length("Chase Brown")).endsWith(
                "\n\nHe signed a three-year deal in 2025, with $12 million guaranteed.");
    }

    @Test
    void anExtensionInTheNewsIsNotContradictedByTheOldDeal() throws Exception {
        open(Contract.rookie(DraftLeague.gsisId(NACUA), "WR", 2023, 4));
        news(NACUA, new Story("2026-12-30", "Puka Nacua Signs Four-Year Extension",
                "Nacua agreed to a four-year extension with the Rams, per ESPN's Adam Schefter."));

        assertThat(length("Puka Nacua")).startsWith("<b>Puka Nacua just got a new deal.</b>")
                .doesNotContain("March");
    }

    @Test
    void anExtensionNewerThanTheContractFileIsNotMistakenForTheDealBeforeIt() throws Exception {
        open(Contract.signed(DraftLeague.gsisId(BROWN), "RB", 2026, 2, 12));
        clock.set(Instant.parse("2027-01-10T20:00:00Z"));
        news(BROWN, new Story("2027-01-09", "Chase Brown Signs Three-Year Extension",
                "Brown agreed to a three-year extension, per ESPN's Adam Schefter."));

        assertThat(length("Chase Brown")).startsWith("<b>Chase Brown just got a new deal.</b>");
    }

    @Test
    void newsOfADealTheContractFileHoldsIsNotRepeatedAsNew() throws Exception {
        open(Contract.signed(DraftLeague.gsisId(BROWN), "RB", 2026, 2, 12));
        NflverseStubs.contractsUpdated(nflverse, "2027-01-01T07:00:00Z");
        clock.set(Instant.parse("2027-01-01T20:00:00Z"));
        feeds.updateIfDue();
        news(BROWN, new Story("2026-12-29", "Chase Brown Signs Two-Year Extension",
                "Brown agreed to a two-year extension, per ESPN's Adam Schefter."));

        assertThat(length("Chase Brown")).startsWith(
                "<b>Chase Brown is signed through the 2027-2028 season");
    }

    @Test
    void aPlayerOttoCannotMatchIsNotCalledAFreeAgent() throws Exception {
        open(rookie(NACUA, "WR"));
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.PLAYER_IDS_PATH)).willReturn(aResponse()
                .withBody("sleeper_id,gsis_id,pfr_id,fantasypros_id,position\n"
                        + FLOWERS + "," + DraftLeague.gsisId(FLOWERS) + ",NA,NA,WR\n")));
        clock.set(Instant.parse("2027-01-02T20:00:00Z"));
        feeds.updateIfDue();

        assertThat(length("Puka Nacua")).doesNotContain("free agent");
        assertThat(llm.findAll(postRequestedFor(anyUrl())).getLast().getBodyAsString())
                .contains("I can't look up Puka Nacua's contract right now");
    }

    @Test
    void aPlayerWithoutADealIsProbablyAFreeAgent() throws Exception {
        open(rookie(NACUA, "WR").expired(), flowers());

        assertThat(length("Puka Nacua")).isEqualTo("""
                <b>I don't have a contract for Puka Nacua.</b>

                He's probably a free agent, or he signed too recently for me to have it.""");
    }

    @Test
    void aDealIsNotOverUntilTheNewLeagueYear() throws Exception {
        clock.set(Instant.parse("2027-03-10T18:00:00Z"));
        open(rookie(NACUA, "WR"), flowers());

        assertThat(length("Puka Nacua")).contains("making him a free agent in March.");
        clock.set(Instant.parse("2027-03-20T18:00:00Z"));
        assertThat(length("Puka Nacua")).startsWith("<b>I don't have a contract for");
    }
}
