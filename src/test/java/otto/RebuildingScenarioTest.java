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

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Asks about a star who is out for the season while the user's dynasty team
 * is rebuilding. De'Von Achane's deal and injury news are real.
 */
class RebuildingScenarioTest extends WireSeamTest {

    private static final String ACHANE = "9226";
    private static final String WILLIAMS = "7588";
    private static final int USER = 1;
    private static final int RIVAL = 2;

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private TelegramWebhook webhook;

    private DraftLeague league;

    @BeforeEach
    void inWeekTen() {
        clock.set(Instant.parse("2026-11-12T20:00:00Z"));
        league = new DraftLeague(sleeper, fantasyCalc, nflverse).inSeason(10)
                .pickValued("2027 1st", 3000).pickValued("2027 3rd", 500);
        for (int team = 3; team <= 12; team++) {
            league.record(team, 5, 4);
        }
        league.record(USER, 1, 8).record(RIVAL, 9, 0);
    }

    private DraftLeague achaneOn(int team, double age) {
        return league.pro(team, ACHANE, "De'Von Achane", "RB", "MIA", 5000, age)
                .played(ACHANE, 3, 3, 40).hurt(ACHANE, "IR", "Knee - ACL");
    }

    private void open() {
        open(new Contract(DraftLeague.gsisId(ACHANE), "RB", "Dolphins", true, 2026, 4, 30, 2023,
                2030, 0));
    }

    private void open(Contract deal) {
        league.stub();
        NflverseStubs.contracts(nflverse, deal);
        SleeperStubs.stubStories(sleeper, ACHANE, new Story("2026-11-11",
                "De'Von Achane has Knee Surgery, Recovery Progressing Well",
                "Miami Dolphins head coach Jeff Hafley confirmed that running back De'Von Achane "
                        + "(knee) underwent knee surgery. Achane tore the ACL in his left knee "
                        + "in the Week 3 loss to the Kansas City Chiefs and was placed on "
                        + "season-ending Injured Reserve."));
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        feeds.updateIfDue();
        checkRunner.runCheck();
    }

    private void openRebuilding() throws Exception {
        open();
        rebuild();
    }

    private void rebuild() throws Exception {
        ask("manage_team_direction", OttoJson.MAPPER.createObjectNode().put("action", "set")
                .put("direction", "rebuilding"));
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

    private static ObjectNode achane() {
        return OttoJson.MAPPER.createObjectNode().put("player", "De'Von Achane");
    }

    private String judge() throws Exception {
        return ask("judge_injured_player", achane());
    }

    private String why() throws Exception {
        return ask("judge_injured_player", achane().put("why", true));
    }

    @Test
    void aTeamWinningNowSellsAHurtStarToARebuildingOne() throws Exception {
        achaneOn(RIVAL, 25.2).pro(USER, WILLIAMS, "Javonte Williams", "RB", "DAL", 4500, 26.7);
        openRebuilding();

        assertThat(judge()).isEqualTo("""
                <b>Yeah, I'd try to get De'Von Achane.</b>

                He tore his ACL in Week 3, and GridironGoblin needs players who can help right \
                now. You're rebuilding, so you can wait for him to get healthy.

                I'd offer Javonte Williams first. He's worth a little less than Achane, but he \
                can play for GridironGoblin right away.""");
        assertThat(why()).isEqualTo("""
                Achane is only 25, and he's signed with the Dolphins through the 2030-2031 season.

                Young backs who miss most of a year usually hold their trade value. Older ones \
                usually don't, so I wouldn't do this for a 28-year-old.""");
    }

    @Test
    void withNobodyOldEnoughToOfferTheKindOfPlayerIsNamed() throws Exception {
        achaneOn(RIVAL, 25.2);
        openRebuilding();

        assertThat(judge()).endsWith(
                "I'd offer an older player who can play for GridironGoblin right away.");
    }

    @Test
    void anotherRebuildingTeamHasNoReasonToSellCheap() throws Exception {
        achaneOn(RIVAL, 25.2).record(RIVAL, 0, 9).worthLittle(RIVAL)
                .pickValued("2027 1st (Early)", 4400);
        openRebuilding();

        assertThat(judge()).isEqualTo("""
                <b>I wouldn't chase De'Von Achane right now.</b>

                GridironGoblin is rebuilding too and can wait for Achane to get healthy just like \
                you can. That means there's no reason to sell him cheap.

                If you still want him, a fair price is around an early 2027 first and an \
                early third.""");
    }

    @Test
    void aBackTheWholeMarketRanksLowIsNotATopOneForLeadingTheLeaguesRosters() throws Exception {
        achaneOn(RIVAL, 25.2).rankedAtHisPosition(ACHANE, 30);
        openRebuilding();

        assertThat(judge()).doesNotContain("You're rebuilding");
    }

    @Test
    void aHurtStarTheUserHoldsIsKept() throws Exception {
        achaneOn(USER, 25.2).pickValued("2027 1st (Early)", 6000);
        openRebuilding();

        String keep = """
                <b>No, I'd keep De'Von Achane.</b>

                You aren't trying to win right now, so you can wait for him. He should have a \
                chance to be ready for the start of next season.

                I'd only trade him for a really great offer, like an early 2027 first.""";
        assertThat(judge()).isEqualTo(keep);
        assertThat(ask("find_buy_low_sell_high", achane())).isEqualTo(keep);
    }

    @Test
    void anOlderHurtPlayerIsTradedInstead() throws Exception {
        achaneOn(USER, 28.1);
        openRebuilding();

        assertThat(judge()).startsWith("""
                <b>Yeah, I'd try to trade De'Von Achane.</b>

                He tore his ACL in Week 3, and he's already 28.""");
    }

    @Test
    void anOlderHurtPlayerOnAnotherTeamIsLeftAlone() throws Exception {
        achaneOn(RIVAL, 28.1);
        openRebuilding();

        assertThat(judge()).startsWith("<b>No, I'd leave De'Von Achane alone.</b>");
    }

    @Test
    void tradesBeingClosedIsSaid() throws Exception {
        achaneOn(RIVAL, 25.2).tradesClosedAfter(8);
        openRebuilding();

        assertThat(judge()).endsWith("Trades are closed in your league right now, so make an "
                + "offer once they open again.");
    }

    @Test
    void aLateTearMightCostTheStartOfNextSeason() throws Exception {
        achaneOn(USER, 25.2).inSeason(16).played(ACHANE, 14, 3, 40);
        clock.set(Instant.parse("2026-12-24T20:00:00Z"));
        openRebuilding();

        assertThat(judge()).contains("He might miss the start of next season, but that won't "
                + "hurt you much.");
    }

    @Test
    void onceTheSeasonIsOverAWinningTeamCanWaitToo() throws Exception {
        achaneOn(RIVAL, 25.2).inSeason(18);
        clock.set(Instant.parse("2027-01-07T20:00:00Z"));
        openRebuilding();

        assertThat(judge()).contains("Your league's season is over, so GridironGoblin can wait "
                + "for Achane to get healthy just like you can.");
    }

    @Test
    void aPlayerWhoIsNotAStarGetsTheUsualAnswer() throws Exception {
        achaneOn(USER, 25.2).valued(ACHANE, 100);
        openRebuilding();

        assertThat(judge()).isEqualTo("The model's own words.");
    }

    @Test
    void aUserWhoIsNotRebuildingGetsTheUsualAnswer() throws Exception {
        achaneOn(USER, 25.2);
        open();

        assertThat(judge()).isEqualTo("The model's own words.");
    }

    @Test
    void aTeamThatIsNotWinningIsNotSaidToNeedHelpNow() throws Exception {
        achaneOn(3, 25.2).record(3, 2, 7);
        openRebuilding();

        assertThat(judge()).startsWith("<b>Yeah, I'd try to get De'Von Achane.</b>")
                .contains("He tore his ACL in Week 3, so he can't help").doesNotContain("needs");
    }

    @Test
    void bothWaysOfAskingAgreeWhenHisDealIsEndingToo() throws Exception {
        achaneOn(USER, 28.1).played(ACHANE, 7, 10, 102);
        open(Contract.rookie(DraftLeague.gsisId(ACHANE), "RB", 2023, 4));
        rebuild();

        assertThat(judge()).startsWith("<b>Yeah, I'd try to trade De'Von Achane.</b>")
                .contains("He tore his ACL this season");
        assertThat(ask("find_buy_low_sell_high", achane())).isEqualTo(judge());
    }
}
