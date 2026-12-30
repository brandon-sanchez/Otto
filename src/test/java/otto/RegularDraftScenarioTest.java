package otto;

import java.time.Instant;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.DraftLeague;
import otto.harness.OutboundStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.storage.OttoJson;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/** Asks about picks in drafts that take everyone, in August 2026. */
class RegularDraftScenarioTest extends WireSeamTest {

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private TelegramWebhook webhook;

    private DraftLeague league;

    @BeforeEach
    void inAugust() {
        clock.set(Instant.parse("2026-08-20T18:00:00Z"));
        league = new DraftLeague(sleeper, fantasyCalc, nflverse);
    }

    private void open() {
        league.stub();
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        feeds.updateIfDue();
        checkRunner.runCheck();
    }

    private String ask(ObjectNode question) throws Exception {
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.llmCallsToolThenPhrases(llm, "advise_draft_pick", question.toString(),
                "The model's own words.");
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("Who do I take?")))
                .isEqualTo(WebhookResult.OK);
        String body = telegram.findAll(postRequestedFor(
                urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))).getLast().getBodyAsString();
        return OttoJson.MAPPER.readTree(body).path("text").asText();
    }

    private static ObjectNode pick(String pick) {
        return OttoJson.MAPPER.createObjectNode().put("pick", pick);
    }

    private static ObjectNode nextPick() {
        return OttoJson.MAPPER.createObjectNode();
    }

    private String why(ObjectNode question) throws Exception {
        return ask(question.put("why", true));
    }

    @Test
    void anEmptyTeamTakesTheBestPlayerLeft() throws Exception {
        league.redraft().orderedWithUserPicking(6);
        open();

        assertThat(ask(nextPick())).isEqualTo("""
                <b>Take Christian McCaffrey at 1.06.</b>

                He's the best player left, but CeeDee Lamb, Amon-Ra St. Brown and Brock Purdy are \
                worth about the same. It's too early to worry about what you need, so go with \
                whoever you like most.""");
        assertThat(why(nextPick())).isEqualTo("Less than 5% separates McCaffrey, Lamb, St. Brown "
                + "and Purdy in trades right now.");
    }

    @Test
    void theBestPlayerIsTakenOverAPositionTheUserOnlyAsksAbout() throws Exception {
        league.redraft();
        open();

        assertThat(ask(pick("1.01").put("position", "TE"))).isEqualTo("""
                <b>I'd take Jahmyr Gibbs instead.</b>

                He's the best player in this draft, and I wouldn't pass on him for a tight end.

                If you really want a tight end, see what someone would give you for the pick first.""");
    }

    @Test
    void theNextPickInASnakeDraftFillsASpotTheUserHasOpen() throws Exception {
        league.redraft().orderedWithUserPicking(1).pickInOrder(24);
        open();

        assertThat(ask(nextPick())).isEqualTo("""
                <b>Take Jared Goff at 3.01.</b>

                He's the best player left and you need a quarterback. You don't have a \
                quarterback yet.""");
        assertThat(why(nextPick())).isEqualTo("""
                You have 2 starting spots that a quarterback can fill.

                Goff and London, the next best player left, are worth about the same in trades \
                right now.""");
    }

    @Test
    void aKeptPlayerCountsForTheUserAndIsGoneFromTheDraft() throws Exception {
        league.redraft().keeping("9221", "6794").orderedWithUserPicking(1);
        open();

        assertThat(ask(nextPick())).isEqualTo("""
                <b>Take Josh Allen at 1.01.</b>

                He's the best player left and you need a quarterback. You don't have a \
                quarterback yet.""");
        assertThat(ask(pick("1.06"))).isEqualTo("""
                <b>Take CeeDee Lamb.</b>

                He's the best player left and you need a receiver. You still have 3 starting spots \
                to fill there.""");
        assertThat(why(pick("1.06"))).startsWith("You only have Justin Jefferson at receiver so "
                + "far.");
    }

    @Test
    void aDynastyLeaguesFirstDraftTakesEveryone() throws Exception {
        league.startup();
        open();

        assertThat(ask(nextPick())).startsWith("<b>Take Christian McCaffrey with your 1st.</b>");
    }

    @Test
    void theLastPicksFillTheStartingSpotsStillOpen() throws Exception {
        league.redraft().rounds(4).orderedWithUserPicking(1).pickInOrder(24);
        open();

        assertThat(ask(nextPick())).isEqualTo("""
                <b>Take a kicker or a defense.</b>

                You have 2 picks left and you still need both.""");

        league.rounds(6).stub();
        assertThat(ask(nextPick())).isEqualTo("""
                <b>Take Jared Goff at 3.01.</b>

                You have 4 picks left and 9 starting spots to fill, so it's time to get a \
                quarterback. He's the best one left.""");
    }

    @Test
    void aLeagueWithNoDraftComingUpIsToldSo() throws Exception {
        league.redraft().withoutADraft();
        open();

        assertThat(ask(nextPick())).isEqualTo("""
                <b>Your league doesn't have a draft coming up yet.</b>

                It shows up once your commissioner sets one up on Sleeper.

                Ask me again then.""");
    }

    @Test
    void anOrdinalIsARoundInALongDraftAndAPickWhenTheUserSaysPick() throws Exception {
        league.redraft().orderedWithUserPicking(3);
        open();

        assertThat(ask(pick("2nd"))).startsWith("<b>Take ").contains(" at 2.10.</b>");
        assertThat(ask(pick("10th"))).startsWith("<b>Take ").contains(" at 10.10.</b>");
        assertThat(ask(pick("15th pick"))).startsWith("<b>Take ").contains(" at 2.03.</b>");
    }

    @Test
    void aPickFromAnotherYearIsNotAnsweredWithThisYearsPlayers() throws Exception {
        league.redraft().orderedWithUserPicking(3);
        open();

        assertThat(ask(pick("2027 1st"))).startsWith("<b>It's too early to name anyone for "
                + "2027.</b>");
        assertThat(ask(pick("next year's 1st"))).startsWith("<b>It's too early to name anyone "
                + "for 2027.</b>");
    }

    @Test
    void beforeKeepersAreInThePlayerNamedMayBeKept() throws Exception {
        league.redraft().keeping().stillHolding(3, "9221", "6794").orderedWithUserPicking(1);
        open();

        assertThat(ask(nextPick())).startsWith("<b>Take Jahmyr Gibbs at 1.01.</b>")
                .endsWith("\n\nKeepers aren't in yet, so some players may be kept.");
    }

    @Test
    void aTeamThatHasNoKeepersInMayStillKeepSomeone() throws Exception {
        league.redraft().keeping("6794").stillHolding(3, "9221").orderedWithUserPicking(1);
        open();

        assertThat(ask(nextPick())).startsWith("<b>Take Jahmyr Gibbs at 1.01.</b>")
                .endsWith("\n\nSome teams don't have keepers in yet, so some players may be kept.");
    }

    @Test
    void onceTheDraftStartsKeepersAreSettled() throws Exception {
        league.redraft().keeping().stillHolding(3, "6794").orderedWithUserPicking(2)
                .picked("9221");
        open();

        assertThat(ask(nextPick())).startsWith("<b>Take ").doesNotContain("kept");
    }

    @Test
    void aNameThatEndsWithAFullStopEndsTheHeadline() throws Exception {
        league.redraft().rounds(6).orderedWithUserPicking(1).pickInOrder(24)
                .rookieDraftedLast("99001", "Late Riser Jr.", "QB", 9000, "");
        open();

        assertThat(ask(pick("3.01"))).startsWith("<b>Take Late Riser Jr.</b>\n");
    }
}
