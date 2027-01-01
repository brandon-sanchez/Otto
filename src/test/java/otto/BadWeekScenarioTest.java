package otto;

import java.time.Instant;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.OutboundStubs;
import otto.harness.PlayedSeason;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/** Asks why real players had the weeks they had in 2026, on a Wednesday after week 16. */
class BadWeekScenarioTest extends WireSeamTest {

    private static final Instant AFTER_WEEK_16 = Instant.parse("2026-12-30T17:00:00Z");
    private static final Instant DAY_AFTER_CHRISTMAS = Instant.parse("2026-12-26T18:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private TelegramWebhook webhook;

    private PlayedSeason season(int week, Instant now) {
        clock.set(now);
        return new PlayedSeason(sleeper, nflverse, week, now);
    }

    private PlayedSeason afterWeek16() {
        return season(17, AFTER_WEEK_16);
    }

    private void open(PlayedSeason season) {
        season.stub();
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        feeds.updateIfDue();
        checkRunner.runCheck();
    }

    private String ask(String player, Integer week, boolean why) throws Exception {
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.llmCallsToolThenPhrases(llm, "explain_bad_week",
                "{\"player\":\"%s\",\"week\":%s,\"why\":%s}".formatted(player, week, why),
                "The model's own words.");
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("Why was he bad?")))
                .isEqualTo(WebhookResult.OK);
        String body = telegram.findAll(postRequestedFor(
                urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))).getLast().getBodyAsString();
        return JSON.readTree(body).path("text").asText();
    }

    @Test
    void passesHeCouldNotCatchAreNotOnHim() throws Exception {
        open(afterWeek16().starting("DK Metcalf"));

        assertThat(ask("DK Metcalf", null, false)).isEqualTo("""
                <b>Keep starting DK Metcalf.</b>

                That one wasn't on him. He got 11 targets, but only 4 were catchable and he \
                caught all 4.

                They're still throwing to him plenty, so I wouldn't worry.""");
        assertThat(ask("DK Metcalf", null, true)).isEqualTo("It's been like this all year. Only "
                + "61% of his targets have been catchable, and most receivers are around 72%.");
    }

    @Test
    void dropsAreOnHimButNotAReasonToBenchHim() throws Exception {
        open(afterWeek16().starting("Quentin Johnston"));

        assertThat(ask("Quentin Johnston", 15, false)).isEqualTo("""
                <b>That one was on him, but don't bench him for it.</b>

                He dropped 3 passes, and all 9 of his targets were catchable. Drops come and go \
                though, so I'd give him another shot.""");
        assertThat(ask("Quentin Johnston", 15, true)).isEqualTo("""
                He's only dropped 3 others all year.

                I also looked at receivers and tight ends since 2023, and dropping a lot of \
                passes early in a season didn't mean they'd keep doing it.""");
    }

    @Test
    void aGameNobodyHasChartedYetGetsNoVerdict() throws Exception {
        open(season(16, DAY_AFTER_CHRISTMAS).starting("Jaylen Waddle")
                .uncharted("2026_16_BUF_DEN"));

        assertThat(ask("Jaylen Waddle", null, false)).isEqualTo("""
                <b>I can't tell yet if it was him or the passes.</b>

                They still threw to him 8 times, so I wouldn't panic.

                I should know how many of those he could've caught in a day or two, so ask me \
                again then.""");
    }

    @Test
    void aGameThatStaysUnchartedPromisesNothing() throws Exception {
        open(afterWeek16().starting("Jaylen Waddle").uncharted("2026_16_BUF_DEN"));

        assertThat(ask("Jaylen Waddle", 16, false)).isEqualTo("""
                <b>I can't tell yet if it was him or the passes.</b>

                They still threw to him 8 times, so I wouldn't panic.

                I still don't know how many of those he could've caught, so I can't say more \
                than that.""");
    }

    @Test
    void someoneElsesPlayerGetsNoLineupAdvice() throws Exception {
        open(afterWeek16());

        assertThat(ask("DK Metcalf", null, false)).startsWith("""
                <b>That one wasn't on DK Metcalf.</b>

                He got 11 targets, but only 4 were catchable and he caught all 4.""");
        assertThat(ask("Quentin Johnston", 15, false)).isEqualTo("""
                <b>That one was on him, but I wouldn't hold it against him.</b>

                He dropped 3 passes, and all 9 of his targets were catchable. Drops come and go \
                though, so I wouldn't read much into it.""");
    }

    @Test
    void aPlayerOnTheBenchIsNotKeptInTheLineup() throws Exception {
        open(afterWeek16().benching("DK Metcalf"));

        assertThat(ask("DK Metcalf", null, false))
                .startsWith("<b>Don't give up on DK Metcalf.</b>\n\nThat one wasn't on him.");
    }

    @Test
    void aHurtPlayerIsNotWavedIntoTheLineup() throws Exception {
        open(afterWeek16().starting("DK Metcalf").injured("DK Metcalf", "Questionable"));

        assertThat(ask("DK Metcalf", null, false)).isEqualTo("""
                <b>That one wasn't on DK Metcalf.</b>

                He got 11 targets, but only 4 were catchable and he caught all 4.

                He's Questionable right now, so check on him before you start him.""");
    }

    @Test
    void aPlayerLosingHisRoleIsNotStoodBehind() throws Exception {
        open(afterWeek16().starting("Courtland Sutton"));

        assertThat(ask("Courtland Sutton", 14, false)).isEqualTo("""
                <b>That one wasn't on Courtland Sutton.</b>

                He got 6 targets, but only 3 were catchable and he caught 2 of them.

                He's been getting fewer passes lately though, so I wouldn't count on him every \
                week.""");
        assertThat(ask("Courtland Sutton", 14, true)).isEqualTo("""
                It's been like this all year. Only 54% of his targets have been catchable, and \
                most receivers are around 72%.

                He was getting 17% of the passes before, and it's 10% over his last 3 games.""");
    }

    @Test
    void aQuietWeekIsAboutTheWork() throws Exception {
        open(afterWeek16().starting("Aaron Jones"));

        assertThat(ask("Aaron Jones", 9, false)).isEqualTo("""
                <b>He didn't get the ball much that week.</b>

                He got 5 carries and 1 target, and he averages about 16 in his other games.

                One quiet week isn't a trend, so I wouldn't worry yet.""");
        assertThat(ask("Aaron Jones", 9, true)).isEqualTo("He got 14% of the team's carries and "
                + "passes that week, and he averages 27% in his other games.");
    }

    @Test
    void aWeekSpentMostlyOnTheSidelineIsAboutTheSnaps() throws Exception {
        open(afterWeek16().starting("Aaron Jones").snaps("Aaron Jones", "2026_15_DET_MIN", 15, 0.2)
                .snaps("Aaron Jones", "2026_14_MIN_NE", 14, 0.6));

        assertThat(ask("Aaron Jones", 15, false)).startsWith("""
                <b>He barely played that week.</b>

                He was on the field for 20% of the snaps, and he's usually around 60%.""");
    }

    @Test
    void aQuarterbacksWeekIsHisThrowsOrHisReceiversHands() throws Exception {
        open(afterWeek16().starting("Patrick Mahomes"));

        assertThat(ask("Patrick Mahomes", 15, false)).isEqualTo("""
                <b>That one was on him, but I wouldn't bench him over one game.</b>

                Only 60% of his passes were catchable, and he's usually around 76%.""");
        assertThat(ask("Dak Prescott", 5, false)).isEqualTo("""
                <b>That one wasn't all on Dak Prescott.</b>

                His receivers dropped 6 passes.

                I wouldn't change anything over one week.""");
        assertThat(ask("Dak Prescott", 5, true)).isEqualTo("71% of his passes were catchable.");
    }

    @Test
    void aWeekWithHisOldTeamCountsEvenInHisNewTeamsBye() throws Exception {
        open(afterWeek16().starting("DK Metcalf").traded("DK Metcalf", 12, "SEA"));

        assertThat(ask("DK Metcalf", 11, false)).contains("He got 4 targets");
    }

    @Test
    void aWeekThatWasNotBadSaysSo() throws Exception {
        open(afterWeek16().starting("Quentin Johnston"));

        assertThat(ask("Quentin Johnston", null, false)).startsWith("""
                <b>That wasn't a bad week for Quentin Johnston.</b>

                He scored 15.4 points, and he averages 7.2 in his other games.""");
    }

    @Test
    void aWeekWorthStartingIsNotBadWhateverHeDropped() throws Exception {
        open(afterWeek16().starting("Aaron Jones"));

        assertThat(ask("Aaron Jones", 4, false)).isEqualTo("""
                <b>That wasn't a bad week for Aaron Jones.</b>

                He scored 16.8 points, and he averages 10.9 in his other games.

                He's still getting his usual share of the work, so I wouldn't worry.""");
        assertThat(ask("Aaron Jones", 4, true)).startsWith("That was 17th among running backs that "
                + "week.\n\n");
    }

    @Test
    void hisUsualTargetsAreNotAQuietWeekHoweverMuchTheTeamThrew() throws Exception {
        open(afterWeek16().starting("Chris Godwin Jr."));

        assertThat(ask("Chris Godwin Jr.", 3, false)).isEqualTo("""
                <b>I can't pin that one on him or the passes.</b>

                3 of his 4 targets were catchable and he caught all 3.

                He's been getting fewer passes lately though, so I wouldn't count on him every \
                week.""");
    }

    @Test
    void neitherHimNorThePassesIsSaidPlainly() throws Exception {
        open(afterWeek16().benching("Jordyn Tyson"));

        assertThat(ask("Jordyn Tyson", 15, false)).isEqualTo("""
                <b>I can't pin that one on him or the passes.</b>

                4 of his 5 targets were catchable and he caught all 4.

                He's still getting his usual share of the passes, so I wouldn't worry.""");
    }

    @Test
    void aGameThatHasNotBeenPlayedOrPublishedIsNotExplained() throws Exception {
        open(afterWeek16().starting("Jaylen Waddle"));

        assertThat(ask("Jaylen Waddle", 17, false)).isEqualTo("The model's own words.");
    }
}
