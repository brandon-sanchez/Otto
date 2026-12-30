package otto;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.RosterMoveLeague;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Week 17 of the roster-move league, asked about on Saturday. Josh Jacobs
 * starts at RB for Green Bay and averages more than 10 points; every game but
 * the ones a scenario moves starts on Sunday at 1 PM Eastern.
 */
class QuestionableStarterScenarioTest extends WireSeamTest {

    private static final Instant SATURDAY = Instant.parse("2027-01-02T18:00:00Z");
    private static final Instant SUNDAY = Instant.parse("2027-01-03T18:00:00Z");
    private static final Instant MONDAY_NIGHT = Instant.parse("2027-01-05T01:15:00Z");

    private static final String JACOBS = "5850";
    private static final String JACOBS_GSIS = "00-0035700";
    private static final int RB_SLOT = 2;
    private static final String FULL = "Full Participation in Practice";
    private static final String LIMITED = "Limited Participation in Practice";
    private static final String NONE = "Did Not Participate In Practice";

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private TelegramWebhook webhook;

    private RosterMoveLeague league;

    @BeforeEach
    void week17() {
        clock.set(SATURDAY);
        NflverseStubs.rosterMovesThrough(nflverse, 16);
        league = new RosterMoveLeague(sleeper, 17, SATURDAY).everyGameAt(SUNDAY)
                .starting(JACOBS, RB_SLOT)
                .injured(JACOBS, "Questionable");
    }

    private void jacobs(String injury, String practice) {
        NflverseStubs.questionable(nflverse, 17, "GB", JACOBS_GSIS, "RB", injury, practice);
    }

    private String lineup() throws Exception {
        return ask("recommend_lineup", "{}");
    }

    private String ask(String tool, String arguments) throws Exception {
        league.stub();
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        feeds.updateIfDue();
        checkRunner.runCheck();
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.llmCallsToolThenPhrases(llm, tool, arguments, "The model's own words.");
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("Who do I start?")))
                .isEqualTo(WebhookResult.OK);
        String body = telegram.findAll(postRequestedFor(
                urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))).getLast().getBodyAsString();
        return JSON.readTree(body).path("text").asText();
    }

    /** What the answer says about an injured starter: his headline, then the reason below. */
    private static String note(String text) {
        List<String> paragraphs = List.of(text.split("\n\n"));
        return Stream.concat(
                        paragraphs.stream().filter(paragraph -> paragraph.startsWith("🟡 ")),
                        paragraphs.stream()
                                .dropWhile(paragraph -> !paragraph.contains(" is Questionable"))
                                .takeWhile(paragraph -> !paragraph.startsWith("You can also ask")))
                .collect(Collectors.joining("\n\n"));
    }

    @Test
    void aLateStarterWithALimitedPracticeGetsTheBenchPlayerWhoPlaysThatNight() throws Exception {
        jacobs("Ribs", LIMITED);
        league.kickingOff("GB", MONDAY_NIGHT).kickingOff("ARI", MONDAY_NIGHT)
                .userRosters(RosterMoveLeague.WALLACE).projecting(RosterMoveLeague.WALLACE, 70);

        String answer = lineup();

        assertThat(note(answer)).isEqualTo("""
                🟡 <b>Start Josh Jacobs, but have a backup ready.</b>

                Jacobs is Questionable with a rib \
                injury and doesn't play until Monday night. Players like him usually play, so \
                I'd stick with him.

                I'd put him in your Flex spot and move James Cook to RB. If Jacobs is ruled \
                out, you can still swap Harrison Wallace III in, because he also plays \
                Monday.""");
        assertThat(answer)
                .containsSubsequence(
                        "🟡 <b>Start Josh Jacobs, but have a backup ready.</b>\n\n",
                        "Here's your current week 17 lineup:\n\n----- STARTERS -----",
                        "----- BENCH -----", "\n\nI'd keep your lineup as it is",
                        "\n\nJacobs is Questionable")
                .containsOnlyOnce("have a backup ready").containsOnlyOnce("<b>")
                .doesNotContain("\n\n\n");
    }

    @Test
    void aPickupIsNamedWhenNobodyOnTheBenchPlaysThatLate() throws Exception {
        jacobs("Ribs", LIMITED);
        league.kickingOff("GB", MONDAY_NIGHT).kickingOff("ATL", MONDAY_NIGHT);

        assertThat(note(lineup())).endsWith("\n\nI'd pick up Bijan Robinson, who also plays "
                + "Monday. If Jacobs is ruled out, you can still swap Robinson in.");
    }

    @Test
    void aLateStarterNobodyCanCoverIsSaidPlainly() throws Exception {
        jacobs("Ribs", LIMITED);
        league.kickingOff("GB", MONDAY_NIGHT);

        assertThat(note(lineup())).endsWith("Nobody I'd use plays that late, so you'd have to "
                + "decide before the earlier games start whether to risk it.");
    }

    @Test
    void aFullPracticeNeedsNoBackup() throws Exception {
        jacobs("Shoulder", FULL);

        assertThat(note(lineup())).isEqualTo("🟡 <b>Start Josh Jacobs like normal.</b>\n\nJacobs is "
                + "Questionable with a shoulder injury, but he practiced in full, and players "
                + "who do that almost always play.");
    }

    @Test
    void noPracticeIsCloseToACoinFlipAndNamesWhoStartsInstead() throws Exception {
        jacobs("Heel", NONE);
        league.userRosters(RosterMoveLeague.BIGSBY);

        assertThat(note(lineup())).isEqualTo("""
                🟡 <b>Have someone ready for Josh Jacobs.</b>

                Jacobs is Questionable with a heel injury \
                and didn't practice, so it's close to a coin flip.

                If he's active on Sunday, I'd still start him. If he's not, I'd go with Tank \
                Bigsby.""");
    }

    @Test
    void withoutAFinalReportNoOddsAreGiven() throws Exception {
        assertThat(note(lineup())).startsWith("🟡 <b>Keep an eye on Josh Jacobs.</b>\n\nJacobs is "
                + "Questionable. I haven't seen his team's final injury report yet, so I can't "
                + "say how likely he is to play.");
    }

    @Test
    void aReportWithoutAPracticeLevelGivesNoOdds() throws Exception {
        jacobs("Heel", "");

        assertThat(note(lineup())).startsWith("🟡 <b>Keep an eye on Josh Jacobs.</b>\n\nJacobs is "
                + "Questionable with a heel injury. I don't have enough to go on to say how "
                + "likely he is to play.");
    }

    @Test
    void aQuestionablePlayerPickedOverAnotherComesWithTheDoubtAboutHim() throws Exception {
        jacobs("Heel", NONE);

        assertThat(ask("compare_players",
                "{\"first\":\"Josh Jacobs\",\"second\":\"Tank Bigsby\"}")).endsWith("""


                Jacobs is Questionable with a heel injury and didn't practice, so it's close \
                to a coin flip.

                If he's ruled out, go with Bigsby.""");
    }

    @Test
    void onMondayAStarterNobodyCanReplaceIsLeftIn() throws Exception {
        clock.set(MONDAY_NIGHT.minus(Duration.ofHours(7)));
        jacobs("Ribs", LIMITED);
        league.kickingOff("GB", MONDAY_NIGHT);

        assertThat(note(lineup())).endsWith(
                "Nobody on your bench can still replace him, so I'd leave him in.");
    }

    @Test
    void someoneWhoPlaysJustBeforeHimCanStillReplaceHim() throws Exception {
        jacobs("Heel", NONE);
        league.kickingOff("GB", SUNDAY.plus(Duration.ofMinutes(205)))
                .kickingOff("PHI", SUNDAY.plus(Duration.ofMinutes(185)))
                .userRosters(RosterMoveLeague.BIGSBY);

        assertThat(note(lineup())).endsWith("If he's not, I'd go with Tank Bigsby.");
    }

    @Test
    void twoStartersInDoubtNeverGetTheSameLineupMove() throws Exception {
        NflverseStubs.injuryReport(nflverse,
                NflverseStubs.listed(17, "GB", JACOBS_GSIS, "RB", "Ribs", "Questionable", LIMITED),
                NflverseStubs.listed(17, "SF", "00-0033280", "RB", "Calf", "Questionable",
                        LIMITED));
        league.injured("4034", "Questionable").kickingOff("GB", MONDAY_NIGHT)
                .kickingOff("SF", MONDAY_NIGHT).kickingOff("ARI", MONDAY_NIGHT)
                .kickingOff("HOU", MONDAY_NIGHT).userRosters(RosterMoveLeague.WALLACE)
                .userRosters(RosterMoveLeague.HARRISON)
                .projecting(RosterMoveLeague.WALLACE, 70);

        assertThat(lineup()).containsOnlyOnce("move James Cook to RB");
    }

    @Test
    void aStarterWithoutATeamStillGetsALineup() throws Exception {
        league.onTeam(JACOBS, null);

        assertThat(lineup()).contains("----- STARTERS -----");
    }

    @Test
    void aReasonThatIsNoInjuryIsLeftOut() throws Exception {
        jacobs("Personal", LIMITED);

        assertThat(note(lineup())).contains("Jacobs is Questionable, but players like him");
    }
}
