package otto;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.DraftLeague;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.storage.OttoJson;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Asks which rookies to go get, in week 17 of 2026 unless one says so. Two
 * are on the way up: Ted Hurst III at receiver and Jonah Coleman at back.
 */
class RisingRookiesScenarioTest extends WireSeamTest {

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private TelegramWebhook webhook;

    private DraftLeague league;

    @BeforeEach
    void inWeek17() {
        clock.set(Instant.parse("2027-01-02T18:00:00Z"));
        league = new DraftLeague(sleeper, fantasyCalc, nflverse).inSeason(17);
    }

    private void open() {
        league.stub();
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        feeds.updateIfDue();
        checkRunner.runCheck();
    }

    private String ask(boolean why) throws Exception {
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.llmCallsToolThenPhrases(llm, "find_rising_rookies",
                "{\"why\":%s}".formatted(why), "The model's own words.");
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage(
                "Any rookies I should trade for?"))).isEqualTo(WebhookResult.OK);
        String body = telegram.findAll(postRequestedFor(
                urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))).getLast().getBodyAsString();
        return OttoJson.MAPPER.readTree(body).path("text").asText();
    }

    private void userWantsAReceiver() {
        league.userIsShortAt("WR").userHolds(DraftLeague.COLEMAN, "Jonah Coleman", "RB", 9000,
                22.0);
    }

    @Test
    void aReceiverOnTheWayUpIsWorthATrade() throws Exception {
        userWantsAReceiver();
        league.rivalHolds(DraftLeague.HURST);
        open();

        assertThat(ask(false)).isEqualTo("""
                <b>See if you can get Ted Hurst III.</b>

                Tampa Bay has been throwing to him about twice as much since week 11, and you \
                could use another receiver. I'd ask now before his price goes up.""");
        assertThat(ask(true)).isEqualTo("""
                He went from 3.1 targets a game to 6.5, and from 4.2 points to 12.6.

                He could still cool off though. Receivers drafted in round 3 like him turn into \
                starters about 1 time in 4.""");
    }

    @Test
    void aRookieNobodyHasIsPickedUp() throws Exception {
        open();

        assertThat(ask(false)).isEqualTo("""
                <b>Pick up Jonah Coleman.</b>

                Denver has been giving him the ball a lot more since week 11, and you could use \
                another running back.

                Nobody in your league has him, so I'd move before someone else does.""");
        assertThat(ask(true)).isEqualTo("""
                He went from 12.2 carries and targets a game to 19.2, and from 12.6 points to 17.3.

                He could still cool off though. Backs drafted in round 4 or later like him turn \
                into starters about 1 time in 10.""");
    }

    @Test
    void aRookieIsOnlyWatchedOnceTradesAreClosed() throws Exception {
        userWantsAReceiver();
        league.rivalHolds(DraftLeague.HURST).tradesClosedAfter(13);
        open();

        assertThat(ask(false)).isEqualTo("""
                <b>Keep an eye on Ted Hurst III.</b>

                Tampa Bay has been throwing to him about twice as much since week 11, and you \
                could use another receiver.

                Trades are closed in your league right now, so ask about him once they open \
                again.""");
    }

    @Test
    void nobodyIsNamedWhenTheUserIsFineWhereTheRookiesPlay() throws Exception {
        league.userHolds("80001", "Bijan Robinson", "RB", 9000, 24)
                .userHolds("80002", "Jahmyr Gibbs", "RB", 9000, 24);
        open();

        assertThat(ask(false)).isEqualTo("""
                <b>I wouldn't trade for a rookie right now.</b>

                The ones getting the ball more play positions where you're already fine.

                Ask me again in a week or two.""");
        assertThat(ask(true)).isEqualTo("Jonah Coleman is the best of them, and he's a running "
                + "back.");
    }

    @Test
    void aRedraftLeagueHearsNothingAboutLaterSeasons() throws Exception {
        league.redraftInSeason();
        open();

        assertThat(ask(true)).isEqualTo("""
                He went from 12.2 carries and targets a game to 19.2, and from 12.6 points to 17.3.

                He could still cool off though. That's only 6 games so far.""");
    }

    @Test
    void aFewWeeksInItIsTooEarlyToTell() throws Exception {
        clock.set(Instant.parse("2026-10-10T18:00:00Z"));
        league.inSeason(5);
        open();

        assertThat(ask(false)).isEqualTo("""
                <b>It's too early to say which rookies are on the way up.</b>

                They haven't played enough games yet to tell a bigger role from a good week.

                Ask me again after week 9.""");
    }

    @Test
    void rookiesWhoCannotBeMatchedToTheLeagueAreNotCalledQuiet() throws Exception {
        league.stub();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.PLAYER_IDS_PATH)).willReturn(serverError()));
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        feeds.updateIfDue();
        checkRunner.runCheck();

        assertThat(ask(false)).startsWith(
                "<b>I can't tell which rookies are on the way up right now.</b>");
    }

    @Test
    void withoutValuesTheUsersNeedsAreUnknown() throws Exception {
        open();
        league.marketIsOut();

        assertThat(ask(false)).isEqualTo("""
                <b>I can't tell which rookies would help you right now.</b>

                I compare your team with the rest of your league by what players are worth in \
                trades, and I couldn't get that today.

                Ask me again tomorrow.""");
    }

    @Test
    void aRedraftLeaguePastItsDeadlineHearsAboutTheNextDraft() throws Exception {
        userWantsAReceiver();
        league.redraftInSeason().rivalHolds(DraftLeague.HURST).tradesClosedAfter(13);
        open();

        assertThat(ask(false)).isEqualTo("""
                <b>Remember Ted Hurst III for next season's draft.</b>

                Tampa Bay has been throwing to him about twice as much since week 11.

                Another team has him and trades are closed in your league, so you can't get him \
                right now.""");
    }

    @Test
    void aRedraftLeaguePastItsDeadlineHearsAboutARookieItCanPickUp() throws Exception {
        league.userIsShortAt("WR").redraftInSeason().rivalHolds(DraftLeague.HURST)
                .tradesClosedAfter(13);
        open();

        assertThat(ask(false)).startsWith("<b>Pick up Jonah Coleman.</b>");
    }

    @Test
    void aFinishedRedraftSeasonHasNobodyToPickUp() throws Exception {
        clock.set(Instant.parse("2027-01-07T18:00:00Z"));
        league.inSeason(18).redraftInSeason();
        open();

        assertThat(ask(false)).isEqualTo("""
                <b>Remember Jonah Coleman for next season's draft.</b>

                Denver has been giving him the ball a lot more since week 11.

                Your league's season is over, so there's no reason to get him right now.""");
    }

    @Test
    void aNameThatEndsWithAFullStopEndsTheHeadline() throws Exception {
        userWantsAReceiver();
        league.rivalHolds(DraftLeague.HURST).renamed(DraftLeague.HURST, "Ted Hurst Jr.");
        open();

        assertThat(ask(false)).startsWith("<b>See if you can get Ted Hurst Jr.</b>\n");
    }
}
