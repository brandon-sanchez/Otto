package otto;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.events.Event;
import otto.events.EventLog;
import otto.events.EventType;
import otto.format.Spacing;
import otto.harness.Fixtures;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.RosterMoveLeague;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.storage.OttoJson;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

class RosterMoveScenarioTest extends WireSeamTest {

    private static final Instant AFTER_THE_TRADE = Instant.parse("2026-10-14T18:00:00Z");

    private static final Instant AFTER_WEEK_16 = Instant.parse("2026-12-29T18:00:00Z");

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private EventLog eventLog;

    @Autowired
    private TelegramWebhook webhook;

    private RosterMoveLeague week(int week, Instant now) {
        clock.set(now);
        NflverseStubs.rosterMovesThrough(nflverse, week - 1);
        return new RosterMoveLeague(sleeper, week, now);
    }

    private void check(RosterMoveLeague league) {
        league.stub();
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "Another alert.");
        feeds.updateIfDue();
        checkRunner.runCheck();
    }

    private List<Event> moves() {
        return eventLog.all().stream()
                .filter(event -> event.type() == EventType.ALERT_SENT)
                .filter(event -> event.key().startsWith("alert:roster-move:"))
                .toList();
    }

    private void onlyMoveReads(String message, String why) {
        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts())
                .containsEntry("text", message)
                .containsEntry("why", why));
        assertThat(Spacing.breathe(message)).isEqualTo(message);
        assertThat(Spacing.breathe(why)).isEqualTo(why);
    }

    private long messagesSent() {
        return telegram.findAll(postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH)))
                .size();
    }

    @Test
    void aStarterWhoWasJustTradedSitsForABenchPlayerWhoProjectsAsWell() {
        check(week(6, AFTER_THE_TRADE).startingHarrison());

        onlyMoveReads("""
                🔁 <b>Start Josh Jacobs over Marvin Harrison Jr. this week.</b>

                Harrison was \
                just traded to Houston, so I'd wait and see how much they use him.

                Don't drop Harrison though. I'll text you if he's worth starting again.""", """
                Players traded mid-season usually get less work at first. Since 2017 they've gone \
                from about 10 targets and carries a game to 7 in their first two games.

                This week, Jacobs is projected for 12.5 points and Harrison for 11.5.""");
    }

    @Test
    void theSwapIsSentOnceEvenWhenProjectionsAloneCallForIt() {
        check(week(6, AFTER_THE_TRADE).startingHarrison());

        assertThat(eventLog.all()).filteredOn(event -> event.type() == EventType.ALERT_SENT)
                .extracting(Event::key)
                .contains("alert:edge:2026-w6:5850-over-11628");
        assertThat(messagesSent()).isEqualTo(1);
    }

    @Test
    void aTradedStarterNobodyOnTheBenchCanMatchSendsNothing() {
        check(week(6, AFTER_THE_TRADE).startingHarrison()
                .projecting(RosterMoveLeague.HARRISON, 140));

        assertThat(moves()).isEmpty();
    }

    @Test
    void aTradedPlayerAlreadyOnTheBenchSendsNothing() {
        check(week(6, AFTER_THE_TRADE).benchingHarrison());

        assertThat(moves()).isEmpty();
    }

    @Test
    void aPoorFirstGameForHisNewTeamSitsHim() {
        check(week(7, AFTER_THE_TRADE.plus(Duration.ofDays(7))).startingHarrison());

        onlyMoveReads("""
                🔁 <b>Start Josh Jacobs over Marvin Harrison Jr. this week.</b>

                Harrison didn't \
                get much work in his first game for Houston, so I'd sit him for now.

                Don't drop him yet though, because that was only one game.""", """
                Harrison had 4 targets and scored 6.4 points in his first game for Houston.

                He averaged 3 targets and 4.9 points a game in Arizona.

                This week, Jacobs is projected for 12.5 points and Harrison for 11.5.""");
    }

    @Test
    void aTradeThatIsWorkingOutStartsHimOverTheStarterHeBeats() {
        check(week(13, Instant.parse("2026-12-01T18:00:00Z")).benchingHarrison()
                .projecting(RosterMoveLeague.HARRISON, 150));

        onlyMoveReads("🔁 <b>Start Marvin Harrison Jr. over James Cook this week.</b>\n\nHarrison has "
                + "been scoring about twice as much since he got traded to Houston.", """
                He went from 3 targets a game in Arizona to 4 in Houston, and from 4.9 points a \
                game to 8.6.

                He's had 4.0 and 16.3 in his last two.

                This week, Harrison is projected for 15.0 points and Cook for 13.0.""");
        assertThat(messagesSent()).isEqualTo(1);
    }

    @Test
    void aTradeThatIsWorkingOutSendsNothingWhenHeAlreadyStarts() {
        check(week(13, Instant.parse("2026-12-01T18:00:00Z")).startingHarrison());

        assertThat(moves()).isEmpty();
    }

    @Test
    void aTradeThatIsWorkingOutSendsNothingWhenEveryStarterIsBetter() {
        check(week(13, Instant.parse("2026-12-01T18:00:00Z")).benchingHarrison());

        assertThat(moves()).isEmpty();
    }

    @Test
    void aBetterPlayerOnTheBenchStartsWhileThePickupWaits() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster());

        onlyMoveReads("""
                ➕ <b>Pick up Tank Bigsby.</b>

                Saquon Barkley is on injured reserve for the rest \
                of the regular season, so I'd move him to your IR spot and add Bigsby for now.

                Bigsby could turn into a starter or flex option later, but this week I'd start \
                Josh Jacobs in Barkley's spot. Jacobs has had a couple of good games lately.""", """
                Last week AJ Dillon had 14 carries and 4 targets for 7.8 points. Bigsby had 12 \
                carries and 2 targets for 13.7.

                That's only one game, so the split could change.

                This week, Bigsby is projected for 11.6 points and Jacobs for 12.5. Jacobs has \
                averaged 13.7 points over his last three games.""");
    }

    @Test
    void aBenchReceiverStartsInTheFlexWhenABackCanLeaveIt() {
        check(week(17, AFTER_WEEK_16).startingBarkley().userRosters(RosterMoveLeague.WALLACE)
                .withAFullRoster().projecting(RosterMoveLeague.WALLACE, 130));

        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts().get("text"))
                .endsWith("but this week I'd start Harrison Wallace III in your Flex spot and "
                        + "move James Cook to RB. Wallace has had a couple of good games lately."));
    }

    @Test
    void aBetterProjectionAloneDoesNotStartThePickupOverAPlayerInForm() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster()
                .projecting(RosterMoveLeague.BIGSBY, 136));

        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts().get("text"))
                .contains("this week I'd start Josh Jacobs in Barkley's spot."));
    }

    @Test
    void aPickupBetterThanTheWholeBenchStarts() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster()
                .projecting(RosterMoveLeague.BIGSBY, 160));

        assertThat(moves()).singleElement().satisfies(event -> {
            assertThat(event.facts().get("text")).endsWith("\n\nI'd start Bigsby in Barkley's "
                    + "spot this week too, because you don't have a better option on your bench.");
            assertThat(event.facts().get("why"))
                    .contains("\n\nThis week, Bigsby is projected for 16.0 points and Jacobs for "
                            + "12.5.");
        });
    }

    @Test
    void theHurtStartersSlotIsCoveredInOneMessage() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster());

        assertThat(eventLog.all()).filteredOn(event -> event.type() == EventType.ALERT_SENT)
                .extracting(Event::key)
                .contains("alert:legality:2026-w17:slot2:4866:locked-out");
        assertThat(messagesSent()).isEqualTo(1);
    }

    @Test
    void aPickupStaysOnTheBenchWhenTheHurtPlayerLeavesNoSlot() {
        check(week(17, AFTER_WEEK_16).withBarkleyOnTheUsersReserve());

        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts().get("text"))
                .endsWith("so I'd use your open roster spot on Bigsby for now.\n\nBigsby could "
                        + "turn into a starter or flex option later, but I'd keep him on your "
                        + "bench this week."));
    }

    @Test
    void aPickupBetterThanAHealthyStarterNamesHim() {
        check(week(17, AFTER_WEEK_16).withBarkleyOnTheUsersReserve()
                .projecting(RosterMoveLeague.BIGSBY, 180));

        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts().get("text"))
                .endsWith("\n\nI'd start Bigsby over James Cook this week too."));
    }

    @Test
    void aBackupIsNotWorthHoldingInTheLastWeekOfTheSeason() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster().endingInWeek17());

        assertThat(moves()).isEmpty();
    }

    @Test
    void aFreeAgentWhoBarelyBeatsTheBenchIsNotWorthAdding() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster()
                .projecting(RosterMoveLeague.BIGSBY, 108)
                .projecting(RosterMoveLeague.DILLON, 108));

        assertThat(moves()).isEmpty();
    }

    @Test
    void aRedraftManagerWithNoReserveSlotIsToldToDropHim() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster().withNoReserveSlots());

        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts().get("text"))
                .contains("so I'd drop him and add Bigsby for now."));
    }

    @Test
    void aDynastyManagerIsNeverToldToDropHim() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster().withNoReserveSlots()
                .dynasty());

        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts().get("text"))
                .contains("so I'd add Bigsby for now. You'll need to drop someone to make room.")
                .doesNotContain("drop him"));
    }

    @Test
    void aDynastyManagerKeepsHimForNextYear() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster().dynasty()
                .endingInWeek17());

        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts().get("text"))
                .contains("so I'd move him to your IR spot until next year and add Bigsby for now.")
                .contains("Bigsby could turn into a starter or flex option next year, but"));
    }

    @Test
    void aTeammateARivalHoldsIsNeverThePickup() {
        check(week(17, AFTER_WEEK_16).startingBarkley().rivalRosters(RosterMoveLeague.BIGSBY));

        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts().get("text"))
                .startsWith("➕ <b>Pick up AJ Dillon.</b>"));
    }

    @Test
    void nothingIsSentWhenTheUserAlreadyHasTheTeammate() {
        check(week(17, AFTER_WEEK_16).startingBarkley().userRosters(RosterMoveLeague.DILLON));

        assertThat(moves()).isEmpty();
    }

    @Test
    void movesThatInvolveNobodyOnTheRosterSendNothing() {
        check(week(17, AFTER_WEEK_16));

        assertThat(moves()).isEmpty();
    }

    @Test
    void theSameMoveIsNeverSentTwice() {
        RosterMoveLeague league = week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster();
        check(league);
        clock.advance(Duration.ofHours(2));

        checkRunner.runCheck();

        assertThat(moves()).hasSize(1);
    }

    private String ask(String question, String arguments) {
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_roster_move", arguments,
                "Never sent, because the tool's message goes out as it is.");
        telegram.resetRequests();
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage(question)))
                .isEqualTo(WebhookResult.OK);
        List<LoggedRequest> sent = telegram.findAll(
                postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH)));
        assertThat(sent).hasSize(1);
        try {
            return OttoJson.MAPPER.readTree(sent.getFirst().getBodyAsString()).get("text").asText();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void whyRightAfterTheMessageGivesTheNumbersBehindIt() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster());
        clock.advance(Duration.ofMinutes(5));
        llm.resetAll();

        String answer = ask("why?", """
                {"player": "Saquon Barkley", "why": true}""");

        assertThat(answer).isEqualTo("""
                Last week AJ Dillon had 14 carries and 4 targets for 7.8 points. Bigsby had 12 \
                carries and 2 targets for 13.7.

                That's only one game, so the split could change.

                This week, Bigsby is projected for 11.6 points and Jacobs for 12.5. Jacobs has \
                averaged 13.7 points over his last three games.""");
        llm.verify(postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(matchingJsonPath("$.messages[?(@.role == 'assistant')].content",
                        containing("Pick up Tank Bigsby."))));
    }

    @Test
    void whyStillMeansTheMessageAfterAnotherChatTurn() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster());
        clock.advance(Duration.ofMinutes(5));
        llm.resetAll();
        OutboundStubs.llmPhrases(llm, "You're welcome.");
        webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("thanks"));
        clock.advance(Duration.ofMinutes(5));
        llm.resetAll();

        ask("why?", """
                {"player": "Saquon Barkley", "why": true}""");

        llm.verify(postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(matchingJsonPath("$.messages[1].content",
                        containing("Pick up Tank Bigsby.")))
                .withRequestBody(matchingJsonPath("$.messages[2].content", containing("thanks"))));
    }

    @Test
    void aPlayerTradedBackIsNotJudgedByHisOldGamesThere() {
        RosterMoveLeague league = week(17, AFTER_WEEK_16);
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.TRANSACTIONS_2026_PATH))
                .willReturn(aResponse().withBody(Fixtures.read("nflverse/transactions-2026.csv")
                        .stripTrailing() + "\n2026,2026-12-22,trades,TR01,Traded,00-0039849,HAR,"
                        + "Marvin Harrison Jr.,Marvin,Harrison,HOU,ARI\n")));
        check(league);
        llm.resetAll();

        String answer = ask("how has Harrison done since the trade?", """
                {"player": "Marvin Harrison Jr."}""");

        assertThat(answer).startsWith("<b>Marvin Harrison Jr. hasn't played for Arizona yet.</b>");
    }

    @Test
    void theChatSaysWhatATradeDidToAPlayerNobodyHadToRoster() {
        check(week(17, AFTER_WEEK_16));
        llm.resetAll();

        String answer = ask("how has Harrison done since the trade?", """
                {"player": "Marvin Harrison Jr."}""");

        assertThat(answer).isEqualTo("""
                <b>The trade to Houston has helped Marvin Harrison Jr.</b>

                He went from 3 targets a game in Arizona to 5 in Houston, and from 4.9 points a \
                game to 10.8.

                He's had 15.8 and 18.6 in his last two.""");
        assertThat(Spacing.breathe(answer)).isEqualTo(answer);
    }

    @Test
    void whyAfterATradeAnswerGivesTheStatsBehindItInsteadOfRepeatingIt() {
        check(week(17, AFTER_WEEK_16));
        llm.resetAll();
        ask("how has Harrison done since the trade?", """
                {"player": "Marvin Harrison Jr."}""");
        llm.resetAll();

        String answer = ask("why?", """
                {"player": "Marvin Harrison Jr.", "why": true}""");

        assertThat(answer).isEqualTo("""
                He's averaging 4 catches for 42 yards a game in Houston, and averaged 1 catch \
                for 21 yards in Arizona before that.

                He's scored 4 touchdowns in 8 games for Houston, after 1 in 4 games for Arizona.""");
        assertThat(Spacing.breathe(answer)).isEqualTo(answer);
    }

    @Test
    void theChatSaysSoWhenAPlayerWasNeverTraded() {
        check(week(17, AFTER_WEEK_16));
        llm.resetAll();

        ask("what did the trade do for Bigsby?", """
                {"player": "Tank Bigsby"}""");

        llm.verify(postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("no NFL trade on record for Tank Bigsby")));
    }

    @Test
    void theChatNeverSaysHeWasNotTradedWhenTheMovesFileIsMissing() {
        RosterMoveLeague league = week(17, AFTER_WEEK_16);
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.TRANSACTIONS_RELEASE_PATH))
                .willReturn(aResponse().withStatus(503)));
        check(league);
        llm.resetAll();

        ask("how has Harrison done since the trade?", """
                {"player": "Marvin Harrison Jr."}""");

        llm.verify(postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("can't check this season's NFL trades for "
                        + "Marvin Harrison Jr. right now")));
    }
}
