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
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Asks about contracts on December 31, 2026.
 */
class ContractScenarioTest extends WireSeamTest {

    private static final String FLOWERS = "9997";
    private static final String NACUA = "9493";
    private static final String BROWN = "10229";
    private static final String IRVING = "11584";
    private static final String WASHINGTON = "9500";
    private static final String STAFFORD = "421";
    private static final int TWELVE_BETTER = 12;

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
                .pro(1, BROWN, "Chase Brown", "RB", "CIN", 3500, 26.8)
                .played(NACUA, 7, 10, 102);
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

    private String sell(String player) throws Exception {
        return ask("find_buy_low_sell_high", OttoJson.MAPPER.createObjectNode()
                .put("player", player));
    }

    private String whySell(String player) throws Exception {
        return ask("find_buy_low_sell_high", OttoJson.MAPPER.createObjectNode()
                .put("player", player).put("why", true));
    }

    private void brownIsOutsideTheTopTwelve() {
        league.played(BROWN, 15, 5, 60);
        for (int better = 1; better <= TWELVE_BETTER; better++) {
            String id = "88%02d".formatted(better);
            league.pro(3, id, "Back " + id, "RB", "NO", 3000, 25).played(id, 15, 6, 80);
        }
    }

    @Test
    void aStarterOutsideTheTopTwelveIsShoppedBeforeHisDealEnds() throws Exception {
        brownIsOutsideTheTopTwelve();
        open(rookie(BROWN, "RB"));

        assertThat(sell("Chase Brown")).isEqualTo("""
                <b>Yeah, I'd try to trade Chase Brown.</b>

                He's only signed through this season, making him a free agent in March. He might \
                not be the Bengals' main back next year.

                So I'd see what you can get for him before then.""");
        assertThat(whySell("Chase Brown")).isEqualTo("""
                Players like him usually drop off when their contract runs out. Since 2016, about \
                6 in 10 of them scored a lot less the next year.

                For players who were still signed, it was closer to 1 in 3.""");
    }

    @Test
    void noTradeIsSuggestedWhileTradesAreClosed() throws Exception {
        brownIsOutsideTheTopTwelve();
        league.tradesClosedAfter(12);
        open(rookie(BROWN, "RB"));

        assertThat(sell("Chase Brown")).endsWith("Trades are closed in your league right now, so "
                + "see what you can get for him once they open again.");
    }

    @Test
    void aStarIsKeptWithTheNewsAndWhatWouldChangeThat() throws Exception {
        league.hurt(NACUA, "IR", "Knee")
                .pro(0, STAFFORD, "Matthew Stafford", "QB", "LAR", 1500, 38.9)
                .starting(STAFFORD, "1988-02-07");
        open(rookie(NACUA, "WR"));
        news(NACUA, tagReport(),
                new Story("2026-11-22", "Puka Nacua is Expected to be Healthy Ahead of the 2027 "
                        + "Season", "Los Angeles Rams wide receiver Puka Nacua (knee) is expected "
                        + "to be fully healthy ahead of the 2027 season, per ESPN's Adam "
                        + "Schefter."),
                new Story("2026-11-21", "Puka Nacua has Four-to-Five Month Recovery Window",
                        "Nacua is out for the rest of the season."));

        assertThat(sell("Puka Nacua")).isEqualTo("""
                <b>No, I'd keep Puka Nacua.</b>

                He's a free agent in March, but the Rams might use the franchise tag to keep him, \
                according to James Palmer. If they do, I don't expect his usage to change much \
                next season.

                I'd only think about selling if he goes to a new team or Matthew Stafford \
                retires. We wouldn't know how he'd be used after that.""");
        assertThat(whySell("Puka Nacua")).isEqualTo("""
                He had 70 catches for 714 yards in seven games before a knee injury ended his \
                season. Adam Schefter reported that he should be healthy for next season.""");

        news(STAFFORD, new Story("2026-12-30", "Matthew Stafford Could Retire",
                "Stafford could retire after the season, per ESPN's Adam Schefter."));
        assertThat(sell("Puka Nacua")).contains(
                "Matthew Stafford might retire though, according to Adam Schefter.");
    }

    @Test
    void aStarWithoutNewsIsKeptOnWhatStarsUsuallyDo() throws Exception {
        open(rookie(NACUA, "WR"));

        assertThat(sell("Puka Nacua")).isEqualTo("""
                <b>No, I'd keep Puka Nacua.</b>

                He's a free agent in March, but players as good as he is usually keep scoring \
                after their deal runs out.

                I'd only think about selling if he goes to a new team. We wouldn't know how he'd \
                be used there.""");
        assertThat(whySell("Puka Nacua")).startsWith("He has 70 catches for 714 yards in seven "
                + "games. He's 1st among wide receivers in points per game in your league this "
                + "season.\n\nSince 2016,");
    }

    @Test
    void contractsNeverComeUpInARedraftLeague() throws Exception {
        league.redraftInSeason();
        open(rookie(NACUA, "WR"));

        assertThat(sell("Puka Nacua")).doesNotContain("free agent");
    }

    @Test
    void anotherTeamsPlayerAndALongDealAreJudgedOnUsage() throws Exception {
        league.played(FLOWERS, 15, 6, 80);
        open(rookie(FLOWERS, "WR"), rookie(NACUA, "WR").paidThrough(2028));

        assertThat(sell("Zay Flowers")).doesNotContain("free agent");
        assertThat(sell("Puka Nacua")).doesNotContain("free agent");
    }

    private ObjectNode keep(String first, String second) {
        return OttoJson.MAPPER.createObjectNode().put("first", first).put("second", second);
    }

    @Test
    void newsThatAPlayerMightNotBeBackBeatsHisLongerDeal() throws Exception {
        league.pro(1, IRVING, "Bucky Irving", "RB", "TB", 3600, 24.4).valueMoved(IRVING, -3000);
        open(rookie(BROWN, "RB"), Contract.rookie(DraftLeague.gsisId(IRVING), "RB", 2024, 4));
        news(IRVING, new Story("2026-12-27", "Bucky Irving - Not expected back this season",
                "Irving (personal) isn't expected to play again this season, according to Adam "
                        + "Schefter of ESPN."));

        assertThat(ask("choose_keeper", keep("Chase Brown", "Bucky Irving"))).isEqualTo("""
                <b>Keep Chase Brown.</b>

                Irving is signed with the Bucs through the 2027-2028 season, but he's been away \
                from the team for personal reasons. It isn't clear if he'll play for them next \
                year.

                Brown is a free agent in March, but he's still the safer one to keep.""");
        assertThat(ask("choose_keeper", keep("Chase Brown", "Bucky Irving").put("why", true)))
                .isEqualTo("""
                Adam Schefter reported that Irving isn't expected to play again this season. His \
                trade value has also dropped by almost half in the last month.""");
    }

    @Test
    void theSaferContractSettlesPlayersWorthAboutTheSame() throws Exception {
        league.pro(1, IRVING, "Bucky Irving", "RB", "TB", 3400, 24.4);
        open(rookie(BROWN, "RB"), Contract.rookie(DraftLeague.gsisId(IRVING), "RB", 2024, 4));

        assertThat(ask("choose_keeper", keep("Chase Brown", "Bucky Irving"))).isEqualTo("""
                <b>Keep Bucky Irving.</b>

                They're worth about the same, but Irving is signed with the Bucs through the \
                2027-2028 season.

                Brown is a free agent in March, and he could end up anywhere.""");
    }

    @Test
    void aPlayerWorthALotMoreIsKeptWhateverHisDeal() throws Exception {
        open(rookie(NACUA, "WR"), rookie(BROWN, "RB").paidThrough(2029));

        assertThat(ask("choose_keeper", keep("Chase Brown", "Puka Nacua"))).isEqualTo("""
                <b>Keep Puka Nacua.</b>

                He's worth more than twice as much in trades as Brown.

                He's a free agent in March though, so he could be on a new team next year.""");
    }

    @Test
    void anEvenTradeIsSettledByTheLongerDeal() throws Exception {
        inWeek(10);
        league.pro(1, WASHINGTON, "Parker Washington", "WR", "JAX", 4500, 24.8);
        open(flowers(), rookie(WASHINGTON, "WR"));

        assertThat(trade("Zay Flowers", "Parker Washington"))
                .contains("Yeah, I'd take Zay Flowers.")
                .contains("They're worth about the same, but Flowers is signed with the Ravens "
                        + "through the 2031-2032 season.")
                .contains("Washington is a free agent in March, and he could end up anywhere.");
    }

    @Test
    void aTradeThatIsNotEvenKeepsItsVerdict() throws Exception {
        inWeek(10);
        league.pro(1, WASHINGTON, "Parker Washington", "WR", "JAX", 2000, 24.8);
        open(flowers(), rookie(WASHINGTON, "WR"));

        assertThat(trade("Zay Flowers", "Parker Washington")).contains("clear edge")
                .doesNotContain("is a free agent in March");
    }

    @Test
    void aTradeAfterTheSeasonIsJudgedOnNextSeason() throws Exception {
        league.pro(1, WASHINGTON, "Parker Washington", "WR", "JAX", 4500, 24.8);
        open(flowers(), rookie(WASHINGTON, "WR"));

        assertThat(trade("Zay Flowers", "Parker Washington"))
                .contains("Yeah, I'd take Zay Flowers.")
                .contains("They're worth about the same, but Flowers is signed")
                .contains("The regular season is over, so this is the whole answer");
        assertThat(trade("Zay Flowers", "Puka Nacua")).contains("No, I'd keep Puka Nacua.")
                .contains("He's worth about 80% more in trades than Flowers.");
    }

    private void inWeek(int week) {
        clock.set(Instant.parse("2026-11-12T20:00:00Z"));
        league.inSeason(week);
    }

    private String trade(String gets, String gives) throws Exception {
        ask("evaluate_trade", OttoJson.MAPPER.createObjectNode().put("manager", "GridironGoblin")
                .put("gets", gets).put("gives", gives));
        return llm.findAll(postRequestedFor(urlPathMatching(
                OutboundStubs.CHAT_COMPLETIONS_PATH))).getLast().getBodyAsString();
    }

    @Test
    void aTradeForSomeoneTheOtherTeamDoesNotHaveIsNotJudged() throws Exception {
        open(rookie(NACUA, "WR"), rookie(BROWN, "RB"));

        assertThat(trade("Puka Nacua", "Chase Brown")).doesNotContain("I'd take Puka Nacua");
    }

    @Test
    void aTradeAfterTheDeadlineSaysItHasToWait() throws Exception {
        league.tradesClosedAfter(12);
        open(flowers(), rookie(NACUA, "WR"));

        assertThat(trade("Zay Flowers", "Puka Nacua")).contains("Trades are closed in your "
                + "league right now, so it has to wait until they open again.");
    }

    @Test
    void beforeTheSeasonADealThatCoversItIsNoReasonToDropAPlayer() throws Exception {
        clock.set(Instant.parse("2026-08-20T20:00:00Z"));
        league.pro(1, IRVING, "Bucky Irving", "RB", "TB", 3400, 24.4);
        open(rookie(BROWN, "RB"), Contract.rookie(DraftLeague.gsisId(IRVING), "RB", 2024, 4));

        assertThat(ask("choose_keeper", keep("Chase Brown", "Bucky Irving")))
                .startsWith("<b>You can't go wrong with either one.</b>");
    }

    @Test
    void anExtensionOnADealSignedThisYearIsNews() throws Exception {
        open(Contract.signed(DraftLeague.gsisId(BROWN), "RB", 2026, 1, 5));
        news(BROWN, new Story("2026-12-30", "Chase Brown Signs Three-Year Extension",
                "Brown agreed to a three-year extension, per ESPN's Adam Schefter."));

        assertThat(length("Chase Brown")).startsWith("<b>Chase Brown just got a new deal.</b>");
    }

    @Test
    void playersWithTheSameSurnameAreCalledByTheirFullNames() throws Exception {
        league.pro(1, "5859", "A.J. Brown", "WR", "PHI", 3600, 29.5);
        open(rookie(BROWN, "RB"), Contract.signed(DraftLeague.gsisId("5859"), "WR", 2024, 5, 84));

        assertThat(ask("choose_keeper", keep("Chase Brown", "A.J. Brown")))
                .contains("but A.J. Brown is signed with the Eagles")
                .contains("Chase Brown is a free agent in March");
    }

    @Test
    void anInjuryReadsNaturally() throws Exception {
        league.hurt(NACUA, "IR", "Ankle");
        open(rookie(NACUA, "WR"));
        news(NACUA, new Story("2026-12-20", "Puka Nacua Done for the Season",
                "Nacua (ankle) is out for the season."));

        assertThat(whySell("Puka Nacua")).contains("before an ankle injury ended his season.");
    }
}
