package otto;

import java.time.Instant;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.RosterMoveLeague;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Asks about hurt players in the roster-move league, on the Saturday of week
 * 15 unless a scenario says otherwise. The league's final ends in week 18.
 */
class InjuryOutlookScenarioTest extends WireSeamTest {

    private static final String JACOBS = "5850";
    private static final String JACOBS_GSIS = "00-0035700";
    private static final String GOEDERT = "6813";
    private static final String BARKLEY_GSIS = "00-0034844";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private TelegramWebhook webhook;

    private RosterMoveLeague league;

    private RosterMoveLeague week(int week, Instant now) {
        clock.set(now);
        NflverseStubs.rosterMovesThrough(nflverse, week - 1);
        league = new RosterMoveLeague(sleeper, week, now);
        return league;
    }

    private RosterMoveLeague week15() {
        return week(15, Instant.parse("2026-12-19T18:00:00Z"));
    }

    private RosterMoveLeague week17() {
        return week(17, Instant.parse("2027-01-02T18:00:00Z"));
    }

    private void open() {
        league.stub();
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        feeds.updateIfDue();
        checkRunner.runCheck();
    }

    private String ask(String player, boolean why) throws Exception {
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_injury_outlook",
                "{\"player\":\"%s\",\"why\":%s}".formatted(player, why),
                "The model's own words.");
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("Hold him?")))
                .isEqualTo(WebhookResult.OK);
        String body = telegram.findAll(postRequestedFor(
                urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))).getLast().getBodyAsString();
        return JSON.readTree(body).path("text").asText();
    }

    private String about(String player) throws Exception {
        return ask(player, false);
    }

    private String whyAbout(String player) throws Exception {
        return ask(player, true);
    }

    @Test
    void aGoodPlayerWithACommonInjuryIsHeldOnTheUsualAbsence() throws Exception {
        week15().injured(JACOBS, "Out", "Ankle");
        open();

        assertThat(about("Josh Jacobs")).isEqualTo("""
                <b>Hold on to Josh Jacobs.</b>

                He's out with an ankle injury, and players who \
                come back from one usually miss about two games.

                I'd put him in your IR spot, so you can use his roster spot on someone else. He \
                may not get his full workload in his first game back.""");
        assertThat(whyAbout("Josh Jacobs")).isEqualTo("Since 2023, about 2 out of 3 fantasy "
                + "regulars ruled out with an ankle injury came back that season.");
    }

    @Test
    void aPlayerOutLongerThanUsualGetsNoGuess() throws Exception {
        week17().injured(RosterMoveLeague.BARKLEY, "Out", "Concussion");
        NflverseStubs.injuryReport(nflverse, NflverseStubs.listed(16, "PHI", BARKLEY_GSIS, "RB",
                "Concussion", "Out", ""));
        open();

        assertThat(about("Saquon Barkley")).contains("He's out with a concussion and has already "
                + "missed one game. Most players who come back from one usually miss about one "
                + "game, so I can't say when he'll be back.");
    }

    @Test
    void anAbsenceThatMayOutlastTheSeasonIsOnlyWorthASpareSpot() throws Exception {
        week17().injured(JACOBS, "Out", "Knee").withNoReserveSlots();
        open();

        assertThat(about("Josh Jacobs")).isEqualTo("""
                <b>Hold on to Josh Jacobs if you have the room.</b>

                He's out with a knee injury, \
                and players who come back from one usually miss about three games. He may not be \
                back before your season ends.

                You don't have an IR spot open for him, so he'll take up a bench spot. He may \
                not get his full workload in his first game back.""");
    }

    @Test
    void anInjuryTooRareToCompareGetsNoTimeline() throws Exception {
        week15().injured(JACOBS, "Out", "Toe");
        open();

        assertThat(about("Josh Jacobs")).startsWith("<b>Hold on to Josh Jacobs.</b>\n\nHe's out with "
                + "a toe injury. I don't have enough to go on to say how long he'll miss.");
    }

    @Test
    void nobodyOutIsWorthHoldingInTheLastWeekOfARedraftSeason() throws Exception {
        week17().injured(JACOBS, "Out", "Toe").endingInWeek17();
        open();

        assertThat(about("Josh Jacobs")).isEqualTo("<b>You can drop Josh Jacobs.</b>\n\nHe's out "
                + "with a toe injury, and this is the last week of your season.");
    }

    @Test
    void theNewsComesBeforeTheUsualAbsence() throws Exception {
        week15().injured(JACOBS, "Out", "Knee");
        open();
        SleeperStubs.stubStory(sleeper, JACOBS, "Josh Jacobs out for the season",
                Instant.parse("2026-12-15T18:00:00Z"));

        assertThat(about("Josh Jacobs")).isEqualTo("<b>You can drop Josh Jacobs.</b>\n\nHe's out "
                + "for the season with a knee injury.");
        assertThat(whyAbout("Josh Jacobs")).isEqualTo("The report from December 15 says: "
                + "\"Josh Jacobs out for the season\"");
    }

    @Test
    void aReturnDateTheNewsGotWrongIsNotRepeated() throws Exception {
        week15().injured(GOEDERT, "Out", "Knee");
        open();
        SleeperStubs.stubStory(sleeper, GOEDERT, "Goedert expected to miss 2-3 weeks",
                Instant.parse("2026-11-10T18:00:00Z"));

        assertThat(about("Dallas Goedert")).startsWith("<b>Hold on to Dallas Goedert if you have "
                + "the room.</b>\n\nHe's out with a knee injury. The date the news gave for "
                + "his return has passed, so I can't "
                + "say when he'll be back.");
    }

    @Test
    void injuredReserveTooLateInTheYearEndsHisSeason() throws Exception {
        week17().startingBarkley().dynasty();
        open();

        assertThat(about("Saquon Barkley")).startsWith("<b>Hold on to Saquon Barkley for next "
                + "year.</b>\n\nHe's on injured reserve and can't play again this regular season.");
        assertThat(whyAbout("Saquon Barkley")).startsWith("He went on injured reserve on "
                + "December 23, and players on it have to miss at least four games.");
    }

    @Test
    void aFreeAgentWhoWasntScoringIsLeftOnWaivers() throws Exception {
        week15().injured(RosterMoveLeague.HARRISON, "Out", "Toe");
        open();

        assertThat(about("Marvin Harrison Jr.")).startsWith("<b>Leave Marvin Harrison Jr. on "
                + "waivers.</b>").endsWith("He wasn't scoring much before he got hurt.");
    }

    @Test
    void aFreeAgentWorthWaitingForIsStashed() throws Exception {
        week15().injured(JACOBS, "Out", "Ankle").nobodyRosters(JACOBS);
        open();

        assertThat(about("Josh Jacobs")).startsWith("<b>Pick up Josh Jacobs and stash him.</b>")
                .contains("\n\nI'd put him in your IR spot once you have him.");
    }

    @Test
    void aDoubtfulPlayerIsNotCountedOn() throws Exception {
        week17().injured(JACOBS, "Doubtful", "Toe");
        open();

        assertThat(about("Josh Jacobs")).isEqualTo("<b>Don't count on Josh Jacobs this week.</b>\n\n"
                + "He's Doubtful with a toe injury, and players listed that way almost never "
                + "play.");
    }

    @Test
    void aQuestionablePlayerTheUserDoesNotStartGetsHisOddsAndNoBackup() throws Exception {
        week17().injured(JACOBS, "Questionable", "Heel");
        NflverseStubs.questionable(nflverse, 17, "GB", JACOBS_GSIS, "RB", "Heel",
                "Limited Participation in Practice");
        open();

        assertThat(about("Josh Jacobs")).isEqualTo("<b>Josh Jacobs will probably play.</b>\n\nHe's "
                + "Questionable with a heel injury, but players like him usually do.");
        assertThat(whyAbout("Josh Jacobs")).isEqualTo("He got in a limited practice. Since 2023, "
                + "good fantasy players in that spot have played about 7 times out of 10.");
    }

    @Test
    void aHealthyPlayerHasNothingToJudge() throws Exception {
        week17();
        open();

        assertThat(about("Tank Bigsby")).isEqualTo("The model's own words.");
    }

    @Test
    void aStoryFromTheDayBeforeHisLastGameIsAboutAnotherInjury() throws Exception {
        week15().injured(RosterMoveLeague.BIGSBY, "Out", "Ankle");
        open();
        SleeperStubs.stubStory(sleeper, RosterMoveLeague.BIGSBY,
                "Tank Bigsby out for the season", Instant.parse("2026-12-12T19:00:00Z"));

        assertThat(about("Tank Bigsby")).contains("usually miss about two games");
    }

    @Test
    void anOldStoryIsLeftOutEvenWhenTheScheduleLacksHisLastGame() throws Exception {
        week15().injured(JACOBS, "Out", "Ankle");
        open();
        SleeperStubs.stubStory(sleeper, JACOBS, "Josh Jacobs out for the season",
                Instant.parse("2026-10-01T18:00:00Z"));

        assertThat(about("Josh Jacobs")).contains("usually miss about two games");
    }

    @Test
    void aGameAlreadyPlayedThisWeekIsHisLastGame() throws Exception {
        week(15, Instant.parse("2026-12-21T18:00:00Z"))
                .injured(RosterMoveLeague.BIGSBY, "Out", "Ankle");
        NflverseStubs.rosterMovesThrough(nflverse, 15);
        open();
        SleeperStubs.stubStory(sleeper, RosterMoveLeague.BIGSBY,
                "Tank Bigsby out for the season", Instant.parse("2026-12-16T19:00:00Z"));

        assertThat(about("Tank Bigsby")).doesNotContain("for the season");
    }

    @Test
    void aStorysRangeStartsNoSoonerThanInjuredReserveAllows() throws Exception {
        week(11, Instant.parse("2026-11-21T18:00:00Z")).startingBarkley();
        NflverseStubs.barkleyReservedOn(nflverse, "2026-11-17");
        open();
        SleeperStubs.stubStory(sleeper, RosterMoveLeague.BARKLEY,
                "Saquon Barkley expected to miss 2-6 weeks",
                Instant.parse("2026-11-18T18:00:00Z"));

        assertThat(about("Saquon Barkley")).contains("He's on injured reserve and will probably "
                + "miss four to six more weeks.");
        assertThat(whyAbout("Saquon Barkley")).isEqualTo("The report from November 18 says: "
                + "\"Saquon Barkley expected to miss 2-6 weeks\"\n\nHe went on injured reserve on "
                + "November 17, and players on it have to miss at least four games.");
    }

    @Test
    void theReserveRuleBeatsAStoryThatGivesAnEarlierReturn() throws Exception {
        week17().startingBarkley();
        open();
        SleeperStubs.stubStory(sleeper, RosterMoveLeague.BARKLEY,
                "Saquon Barkley expected to miss 2-3 weeks",
                Instant.parse("2026-12-21T18:00:00Z"));

        assertThat(about("Saquon Barkley")).startsWith("<b>You can drop Saquon Barkley.</b>\n\nHe's "
                + "on injured reserve and can't play again this regular season.");
    }

    @Test
    void aPlayerAllowedBackWeeksAgoIsNotGivenAPastWeek() throws Exception {
        week17().startingBarkley();
        NflverseStubs.rosterMovesThrough(nflverse, 6);
        NflverseStubs.barkleyReservedOn(nflverse, "2026-10-20");
        open();

        assertThat(about("Saquon Barkley")).contains("He's been allowed to come back since week "
                + "12, so I can't say when he will.");
    }

    @Test
    void whyOnAReserveMoveWithoutADateSaysWhatIsMissing() throws Exception {
        week17().injured(JACOBS, "IR", "Knee");
        open();

        assertThat(about("Josh Jacobs")).contains("He's on injured reserve with a knee injury, "
                + "which keeps a player out for at least four games.");
        assertThat(whyAbout("Josh Jacobs")).startsWith("I don't know what day he went on injured "
                + "reserve, so I can't say which week he could be back.");
    }

    @Test
    void aGameThatHasStartedIsNotPredicted() throws Exception {
        week17().injured(JACOBS, "Questionable", "Ribs")
                .kickingOff("GB", Instant.parse("2027-01-01T01:15:00Z"));
        open();

        assertThat(about("Josh Jacobs")).isEqualTo("<b>It's too late to change Josh Jacobs this "
                + "week.</b>\n\nHis game has already started.");
    }

    @Test
    void aPlayerWhoseGameHasStartedCannotBeMovedYet() throws Exception {
        week17().injured(JACOBS, "Out", "Ankle")
                .kickingOff("GB", Instant.parse("2027-01-01T01:15:00Z"));
        open();

        assertThat(about("Josh Jacobs")).contains("\n\nSleeper won't let you move him until this "
                + "week's games are over. He may not get").doesNotContain("IR spot");
    }

    @Test
    void aFullRosterHasToMakeRoomForAStash() throws Exception {
        week15().injured(JACOBS, "Out", "Ankle").nobodyRosters(JACOBS).withAFullRoster();
        open();

        assertThat(about("Josh Jacobs")).contains("\n\nYou'll need to drop someone to make room. "
                + "I'd put him in your IR spot once you have him.");
    }

    @Test
    void aPlayerInAnIrSpotIsHeldWithoutAskingForRoom() throws Exception {
        week17().injured(RosterMoveLeague.BARKLEY, "Out", "Knee").withBarkleyOnTheUsersReserve();
        open();

        assertThat(about("Saquon Barkley")).startsWith("<b>You can drop Saquon Barkley if you need "
                + "his IR spot.</b>");
    }

    @Test
    void aReasonThatIsNoInjuryIsLeftOut() throws Exception {
        week15().injured(JACOBS, "Out", "Personal");
        open();

        assertThat(about("Josh Jacobs")).contains("</b>\n\nHe's out. I don't have enough");
    }

    @Test
    void aFinishedSeasonIsSaidToBeOver() throws Exception {
        week(18, Instant.parse("2027-01-09T18:00:00Z")).injured(JACOBS, "Out", "Toe")
                .endingInWeek17();
        open();

        assertThat(about("Josh Jacobs")).contains("and your season is over.");
    }
}
