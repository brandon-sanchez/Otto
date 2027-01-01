package otto;

import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.DraftLeague;
import otto.harness.Fixtures;
import otto.harness.OutboundStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.storage.OttoJson;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/** Asks about picks in the draft league, in May 2026 after the NFL draft unless one says so. */
class RookieDraftScenarioTest extends WireSeamTest {

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private TelegramWebhook webhook;

    private DraftLeague league;

    @BeforeEach
    void inMay() {
        clock.set(Instant.parse("2026-05-10T18:00:00Z"));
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

    private void withJeremiahSmith() {
        league.rookieDraftedFirst("", "Jeremiah Smith", "WR", 8200, "1");
        open();
    }

    @Test
    void theBestPlayerInTheClassIsTakenOverANeed() throws Exception {
        withJeremiahSmith();

        assertThat(ask(pick("1.01"))).isEqualTo("""
                <b>Take Jeremiah Smith.</b>

                I know you need a running back, but he's the best player in this class and I \
                wouldn't pass on him for that.

                If you really want a back, see what someone would give you for the pick first.""");
        assertThat(why(pick("1.01"))).isEqualTo("""
                Your best backs are Derrick Henry and Aaron Jones, and they're both 32, so you do \
                need one soon.

                But Smith is worth a lot more than any back you could take here. It's easier to \
                trade for a back later than to trade for a player like him.""");
    }

    @Test
    void aBackIsNotTakenWellBeforeHeUsuallyGoes() throws Exception {
        open();

        assertThat(ask(pick("1.05").put("position", "RB"))).isEqualTo("""
                <b>I'd take KC Concepcion instead.</b>

                The best back left is Jadarian Price, but 1.05 is too early for him. He should \
                still be there around 1.09.

                If you want Price, try trading back a few spots.""");
        assertThat(why(pick("1.05").put("position", "RB"))).isEqualTo("""
                Concepcion is worth about 40% more than Price in trades right now.

                I do like Price for your team. From 2017 to 2023, 9 of the 11 backs drafted in \
                round 1 became fantasy starters within three years. I just wouldn't take him that \
                early.""");
    }

    @Test
    void needDecidesBetweenPlayersWorthAboutTheSame() throws Exception {
        open();

        assertThat(ask(pick("1.08").put("tradedBack", true))).isEqualTo("""
                <b>Then take Jadarian Price.</b>

                He, Denzel Boston and Omar Cooper Jr. are all worth about the same, so I'd go \
                with the one you need. Henry and Jones won't be around much longer.""");
        assertThat(why(pick("1.08").put("tradedBack", true))).isEqualTo("""
                Your best backs are Derrick Henry and Aaron Jones, and they're both 32, so you do \
                need one soon.

                Less than 5% separates Price, Boston and Cooper in trades right now.

                From 2017 to 2023, 9 of the 11 backs drafted in round 1 became fantasy starters \
                within three years. That's a small group, so treat it as a lean.""");
    }

    @Test
    void aLatePickIsALongShot() throws Exception {
        open();

        assertThat(ask(pick("3.05"))).isEqualTo("""
                <b>Take a running back, or trade the pick.</b>

                It's a long shot either way. Backs the NFL drafts in round 4 or later turn into \
                starters about 1 time in 10, and receivers almost never do.""");
        assertThat(why(pick("3.05"))).isEqualTo("""
                From 2017 to 2023, 10 of the 105 backs drafted in round 4 or later became fantasy \
                starters within three years. For receivers it was 4 of 124.

                If you keep the pick, Adam Randall is the best back who should still be there.""");
    }

    @Test
    void theUsersNextPickInALiveDraftSkipsWhoIsGone() throws Exception {
        league.orderedWithUserPicking(8).picked("13279").picked("13287").picked("13286");
        open();

        assertThat(ask(nextPick())).isEqualTo("""
                <b>Take Makai Lemon at 1.08.</b>

                You do need a running back, but 1.08 is too early for Emmett Johnson, the best \
                one left. He should still be there around 1.12.

                If you want Johnson, try trading back a few spots.""");
        assertThat(ask(pick("1.02"))).isEqualTo("""
                <b>1.02 has already been made.</b>

                Tell me which pick is next for you and I'll say who to take.""");
    }

    @Test
    void aPickTheUserDoesNotOwnIsAnsweredWhereItUsuallyFalls() throws Exception {
        league.orderedWithUserPicking(8);
        open();

        assertThat(ask(pick("my 2026 1st"))).startsWith("<b>Take Jadarian Price at 1.08.</b>");
        assertThat(ask(pick("late 1st"))).endsWith("\n\nYou don't have a pick there right now, so "
                + "I went with 1.10.").doesNotContain("draft order");
    }

    @Test
    void aPlayerWhoGoesHereButIsWorthLessIsNotTaken() throws Exception {
        league.rookieDraftedLast("99001", "Late <Riser>", "WR", 2700, "1");
        open();

        assertThat(ask(pick("1.09"))).isEqualTo("""
                <b>Take Late &lt;Riser&gt;.</b>

                The best back left is Jadarian Price, but he's worth less than &lt;Riser&gt; in \
                trades.

                If you really want a back, see what someone would give you for the pick first.""");
    }

    @Test
    void aPositionHeHasJustDraftedIsNoLongerANeed() throws Exception {
        league.orderedWithUserPicking(1).picked("13287");
        open();

        assertThat(ask(pick("1.08"))).isEqualTo("""
                <b>Take Denzel Boston.</b>

                He's the best player left, but Jadarian Price and Omar Cooper Jr. are worth about \
                the same. You don't have a position you have to fill, so go with whoever you like \
                most.""");
    }

    @Test
    void aPlayerWhoLastsToTheUsersNextPickCanWait() throws Exception {
        league.orderedWithUserPicking(5).traded(1, 8, DraftLeague.USER);
        open();

        assertThat(ask(nextPick())).isEqualTo("""
                <b>Take KC Concepcion at 1.05.</b>

                You do need a running back, but 1.05 is too early for Jadarian Price, the best one \
                left. He usually goes around 1.09.

                You pick again at 1.08, so look for him there.""");
    }

    @Test
    void theBestPlayerWhoFillsANeedIsAnEasyPick() throws Exception {
        open();

        assertThat(ask(pick("1.04"))).isEqualTo("""
                <b>Take Jonah Coleman.</b>

                He's the best player left and you need a running back. Henry and Jones won't be \
                around much longer.""");
        assertThat(why(pick("1.04"))).isEqualTo("""
                Your best backs are Derrick Henry and Aaron Jones, and they're both 32, so you do \
                need one soon.

                Coleman is worth about 20% more than Concepcion, the next best player left, in \
                trades right now.

                From 2017 to 2023, 10 of the 105 backs drafted in round 4 or later became fantasy \
                starters within three years. So he's still a risk.""");
    }

    @Test
    void aTeamWithNobodyAtAPositionNeedsIt() throws Exception {
        league.userHasNobodyAt("TE");
        open();

        assertThat(ask(pick("1.11"))).isEqualTo("""
                <b>Take Kenyon Sadiq.</b>

                He, Ty Simpson and Antonio Williams are all worth about the same, so I'd go with \
                the one you need. You don't have a tight end yet.""");
    }

    @Test
    void beforeTheOrderIsSetThePlaceOfAPickIsAGuess() throws Exception {
        open();

        assertThat(ask(nextPick())).isEqualTo("""
                <b>Take Jordyn Tyson with your 1st.</b>

                You do need a running back, but 1.06 is too early for Jadarian Price, the best one \
                left. He should still be there around 1.09.

                If you want Price, try trading back a few spots.

                Your league hasn't set the draft order yet, so I'm guessing you pick in the \
                middle, around 1.06.""");
        assertThat(ask(pick("late 1st"))).endsWith("""
                Your league hasn't set the draft order yet, so I'm guessing around 1.10.""");
    }

    @Test
    void withoutDraftPositionsWhereAPlayerGoesIsAGuess() throws Exception {
        league.withoutDraftPositions();
        open();

        assertThat(ask(pick("1.05"))).contains("He should still be there around 1.09. That's my "
                + "guess from trade values, because I can't see where people are drafting him "
                + "right now.");
    }

    @Test
    void beforeTheNflDraftNoRoundSpeaksForAnyone() throws Exception {
        league.beforeTheNflDraft().pricedByDynastyProcessAlone();
        open();

        assertThat(why(pick("1.05").put("position", "RB"))).isEqualTo("""
                Concepcion is worth about 40% more than Price in trades right now.

                Your best backs are Derrick Henry and Aaron Jones, and they're both 32, so you do \
                need one soon.

                The NFL draft hasn't happened yet, so these values can still move a lot.""");
        assertThat(ask(pick("3.05"))).doesNotContain("long shot");
    }

    @Test
    void aListShorterThanTheLeagueGivesWayToOneThatCoversIt() throws Exception {
        league.classOf(20, 11);
        open();

        assertThat(ask(pick("1.05"))).startsWith("<b>Take KC Concepcion.");
    }

    @Test
    void aClassWithoutValuesGetsAPositionToLookAt() throws Exception {
        league.withoutTheClass();
        open();

        assertThat(ask(nextPick())).isEqualTo("""
                <b>It's too early to name anyone.</b>

                The 2026 rookies don't have trade values yet. Look at running backs first. Henry \
                and Jones won't be around much longer.

                Ask me again in a few weeks.""");
        assertThat(why(nextPick())).isEqualTo("""
                Last year's class got trade values in February, before the NFL draft.

                You have a 1st, a 2nd, a 3rd and a 4th in that draft.""");
    }

    @Test
    void anAuctionHasNoPickToPlan() throws Exception {
        league.type("auction");
        open();

        assertThat(ask(nextPick())).isEqualTo("""
                <b>There's no pick to plan in an auction.</b>

                You can bid on anyone, so it comes down to price and not where you draft.

                Ask me what a player is worth before you bid on him.""");
    }

    @Test
    void withoutTheDraftNobodyIsNamed() throws Exception {
        open();
        league.draftIsOutOfReach();

        assertThat(ask(pick("1.05"))).isEqualTo("""
                <b>I can't see your draft right now.</b>

                Sleeper isn't answering, so I don't know who's already been picked.

                Ask me again in a few minutes.""");
    }

    @Test
    void withoutValuesNobodyIsNamed() throws Exception {
        open();
        league.marketIsOut();

        assertThat(ask(pick("1.05"))).isEqualTo("""
                <b>I can't say who to take right now.</b>

                I go by what players are worth in trades, and I couldn't get that today.

                Ask me again tomorrow.""");
    }

    @Test
    void aPickTheDraftDoesNotHaveIsNotAnswered() throws Exception {
        league.orderedWithUserPicking(8);
        IntStream.rangeClosed(1, 4).forEach(round -> league.traded(round, DraftLeague.USER, 2));
        open();

        assertThat(ask(pick("5.01"))).isEqualTo("""
                <b>There's no 5.01 in this draft.</b>

                It has 12 teams and 4 rounds.

                Tell me which pick you mean, like 1.05.""");
        assertThat(ask(nextPick())).isEqualTo("""
                <b>You don't have a pick in this draft.</b>

                You'd have to trade for one. Tell me which pick you're after and I'll say who you \
                could get there.""");
    }

    @Test
    void aPickPastEveryPricedPlayerNamesNobody() throws Exception {
        open();

        assertThat(ask(pick("4.12"))).isEqualTo("""
                <b>Take whoever you like most.</b>

                Everyone people trade for should be gone by 4.12, so I don't have a favorite \
                there.""");
    }

    @Test
    void onceEveryPricedRookieIsTakenNobodyIsNamed() throws Exception {
        league.orderedWithUserPicking(12);
        Fixtures.read("market/rookies-2026.csv").lines().skip(1)
                .forEach(rookie -> league.picked(rookie.split(",")[0]));
        open();

        assertThat(ask(nextPick())).isEqualTo("""
                <b>Take whoever you like most at 4.12.</b>

                Everyone people trade for should be gone by 4.12, so I don't have a favorite \
                there.""");
    }

    @Test
    void aClassWithoutValuesListsOnlyThePicksTheUserStillHas() throws Exception {
        league.withoutTheClass().orderedWithUserPicking(1).picked("13279");
        open();

        assertThat(why(nextPick())).endsWith("\n\nYou have a 2nd, a 3rd and a 4th in that draft.");
    }

    @Test
    void aNumberedPickIsCountedAcrossTheWholeDraft() throws Exception {
        league.orderedWithUserPicking(3);
        open();

        for (String third : List.of("3rd pick", "the third pick", "pick 3", "#3", "3",
                "3rd overall", "3rd pick overall", "3rd overall pick")) {
            assertThat(ask(pick(third))).as(third)
                    .startsWith("<b>Take Fernando Mendoza at 1.03.</b>");
        }
        assertThat(ask(pick("3rd pick of the first round")))
                .startsWith("<b>Take Fernando Mendoza.</b>");
    }

    @Test
    void aRoundIsTheUsersOwnPickInIt() throws Exception {
        league.orderedWithUserPicking(3);
        open();

        for (String third : List.of("3rd", "my 3rd", "my 3rd round pick", "3rd round",
                "third rounder", "round 3", "my 3rd pick")) {
            assertThat(ask(pick(third))).as(third).contains(" at 3.03, or trade the pick.");
        }
    }

    @Test
    void anOrdinalPastTheLastRoundIsAPick() throws Exception {
        league.orderedWithUserPicking(3);
        open();

        assertThat(ask(pick("5th"))).startsWith("<b>Take KC Concepcion at 1.05.</b>");
        assertThat(ask(pick("5th round"))).startsWith("<b>There's no round 5 in this draft.</b>");
    }

    @Test
    void aPickFromAnotherYearIsNotAnsweredWithThisYearsClass() throws Exception {
        open();

        for (String later : List.of("2027 1st", "early 2027 first", "next year's 1st",
                "'27 1st")) {
            assertThat(ask(pick(later))).as(later).isEqualTo("""
                    <b>It's too early to name anyone for 2027.</b>

                    That draft is too far away to know who you could take.

                    If you meant your 2026 draft, tell me which pick, like 1.05.""");
        }
        assertThat(why(pick("2027 1st"))).isEqualTo("I go by what people pay for players in "
                + "trades today, and that can change a lot in a year.");
        assertThat(ask(pick("2025 1st"))).isEqualTo("""
                <b>I can only help with your 2026 draft.</b>

                That's the next one I can see for your league, so I can't say who to take with a \
                2025 pick.

                Tell me which pick you mean in 2026, like 1.05.""");
        assertThat(ask(pick("2026 1.05"))).startsWith("<b>Take KC Concepcion.</b>");

        league.withoutADraft().stub();
        assertThat(ask(pick("next year's 1st"))).contains("The 2027 rookies don't have trade "
                + "values yet.");
    }

    @Test
    void aRoundTheUserTradedAwayIsNotHisBeforeTheOrderIsSet() throws Exception {
        league.traded(1, DraftLeague.USER, 2);
        open();

        assertThat(ask(pick("my 1st"))).endsWith("\n\nYou don't have a pick there right now, so I "
                + "went with 1.06.").doesNotContain("you pick in the middle");
        assertThat(ask(pick("my 2nd"))).endsWith("so I'm guessing you pick in the middle, around "
                + "2.06.");
    }

    @Test
    void aPlayerWhoUsuallyGoesAtTheUsersNextPickCanWait() throws Exception {
        league.orderedWithUserPicking(5).traded(1, 9, DraftLeague.USER);
        open();

        assertThat(ask(nextPick())).endsWith("""
                He usually goes around 1.09.

                You pick again at 1.09, so look for him there.""");
    }

    @Test
    void aNameThatEndsWithAFullStopEndsTheHeadline() throws Exception {
        league.rookieDraftedLast("99001", "Late Riser Jr.", "WR", 9000, "1");
        open();

        assertThat(ask(pick("1.09"))).startsWith("<b>Take Late Riser Jr.</b>\n");
    }
}
