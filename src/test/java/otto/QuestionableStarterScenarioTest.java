package otto;

import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.RosterMoveLeague;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.storage.JsonStore;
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
    private static final String BIJAN = "9509";
    private static final String COOK = "8138";
    private static final String COOK_GSIS = "00-0037248";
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

    @Autowired
    private JsonStore store;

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

    private void check() {
        league.stub();
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        feeds.updateIfDue();
        checkRunner.runCheck();
    }

    private List<String> textsAboutJacobs() {
        return textsAbout("Jacobs");
    }

    private List<String> textsAbout(String player) {
        return telegram.findAll(postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH)))
                .stream().map(QuestionableStarterScenarioTest::text)
                .filter(text -> text.contains(player)).toList();
    }

    private static String text(LoggedRequest request) {
        try {
            return JSON.readTree(request.getBodyAsString()).path("text").asText();
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String ask(String tool, String arguments) throws Exception {
        check();
        return chat(tool, arguments);
    }

    private String chat(String tool, String arguments) throws Exception {
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.llmCallsToolThenPhrases(llm, tool, arguments, "The model's own words.");
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("Who do I start?")))
                .isEqualTo(WebhookResult.OK);
        return text(telegram.findAll(postRequestedFor(
                urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))).getLast());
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
                        "----- BENCH -----", "\n\nI'd keep the same starters",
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
    void aBackupPlanNeverMovesAStarterAnotherPlanDependsOn() throws Exception {
        NflverseStubs.injuryReport(nflverse,
                NflverseStubs.listed(17, "GB", JACOBS_GSIS, "RB", "Ribs", "Questionable", LIMITED),
                NflverseStubs.listed(17, "SF", "00-0033280", "RB", "Calf", "Questionable",
                        LIMITED));
        league.injured("4034", "Questionable").kickingOff("GB", MONDAY_NIGHT)
                .kickingOff("SF", MONDAY_NIGHT).kickingOff("ARI", MONDAY_NIGHT)
                .kickingOff("HOU", MONDAY_NIGHT).userRosters(RosterMoveLeague.WALLACE)
                .userRosters(RosterMoveLeague.HARRISON)
                .projecting(RosterMoveLeague.WALLACE, 70)
                .projecting(RosterMoveLeague.HARRISON, 60);

        assertThat(lineup()).contains("move James Cook to RB")
                .doesNotContain("move Josh Jacobs", "move Christian McCaffrey");
    }

    private void questionableAtRbAndFlexWithTwoReceiversOnTheBench() {
        questionableTonight("SF", "00-0033280", "BUF", COOK_GSIS);
        league.injured(JACOBS, null).injured("4034", "Questionable").injured(COOK, "Questionable")
                .starting(BIJAN, RB_SLOT).lineup(6, COOK).lineup(7, JACOBS).userRosters(JACOBS)
                .nobodyRosters("8112")
                .kickingOff("SF", MONDAY_NIGHT).kickingOff("BUF", MONDAY_NIGHT)
                .kickingOff("ARI", MONDAY_NIGHT).kickingOff("HOU", MONDAY_NIGHT)
                .kickingOff("PHI", MONDAY_NIGHT)
                .userRosters(RosterMoveLeague.WALLACE).userRosters(RosterMoveLeague.HARRISON)
                .projecting(RosterMoveLeague.WALLACE, 70)
                .projecting(RosterMoveLeague.HARRISON, 60);
    }

    private void questionableTonight(String team, String gsisId, String otherTeam,
            String otherGsisId) {
        NflverseStubs.injuryReport(nflverse,
                NflverseStubs.listed(17, team, gsisId, "RB", "Calf", "Questionable", LIMITED),
                NflverseStubs.listed(17, otherTeam, otherGsisId, "RB", "Toe", "Questionable",
                        LIMITED));
    }

    private List<String> texts() {
        return telegram.findAll(postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH)))
                .stream().map(QuestionableStarterScenarioTest::text).toList();
    }

    @Test
    void eachQuestionableStarterGetsHisOwnBackupFromTheBench() throws Exception {
        questionableAtRbAndFlexWithTwoReceiversOnTheBench();

        assertThat(lineup()).contains("move Josh Jacobs to RB", "Harrison Wallace III",
                "Marvin Harrison Jr.")
                .doesNotContain("move James Cook", "move Christian McCaffrey", "pick up");
    }

    @Test
    void noPickupIsTextedWhenTheBenchCoversEveryone() {
        questionableAtRbAndFlexWithTwoReceiversOnTheBench();
        check();

        assertThat(texts()).noneMatch(text -> text.contains("pick up"));
    }

    @Test
    void aStarterAlreadyTextedAboutDoesNotTakeAnotherOnesBackup() {
        questionableTonight("SF", "00-0033280", "BUF", COOK_GSIS);
        league.injured(JACOBS, null).injured(COOK, "Questionable")
                .kickingOff("SF", MONDAY_NIGHT).kickingOff("BUF", MONDAY_NIGHT)
                .kickingOff("ARI", MONDAY_NIGHT).kickingOff("PHI", MONDAY_NIGHT)
                .nobodyRosters("6813");
        check();
        assertThat(texts()).anyMatch(text -> text.contains("pick up"));
        telegram.resetRequests();
        league.userRosters(RosterMoveLeague.BIGSBY).userRosters(RosterMoveLeague.WALLACE)
                .projecting(RosterMoveLeague.WALLACE, 70).injured("4034", "Questionable");
        clock.advance(Duration.ofHours(1));
        check();

        assertThat(texts()).noneMatch(text -> text.contains("pick up"));
    }

    @Test
    void theBenchIsSharedOutSoNobodyIsLeftWithoutABackup() throws Exception {
        NflverseStubs.injuryReport(nflverse,
                NflverseStubs.listed(17, "SF", "00-0033280", "RB", "Calf", "Questionable",
                        LIMITED),
                NflverseStubs.listed(17, "MIN", "00-0036322", "WR", "Toe", "Questionable",
                        LIMITED));
        league.injured(JACOBS, null).injured("4034", "Questionable").injured("6794", "Questionable")
                .starting(BIJAN, RB_SLOT).lineup(6, COOK).lineup(7, JACOBS).userRosters(JACOBS)
                .nobodyRosters("8112").nobodyRosters("6813")
                .kickingOff("SF", MONDAY_NIGHT).kickingOff("MIN", MONDAY_NIGHT)
                .kickingOff("ARI", MONDAY_NIGHT).kickingOff("PHI", MONDAY_NIGHT)
                .userRosters(RosterMoveLeague.WALLACE).userRosters(RosterMoveLeague.DILLON)
                .projecting(RosterMoveLeague.WALLACE, 115)
                .projecting(RosterMoveLeague.DILLON, 100);

        assertThat(lineup()).contains("swap in Harrison Wallace III", "swap in AJ Dillon")
                .doesNotContain("pick up", "I'd put him");
    }

    @Test
    void whenTheStoredStatsCannotBeReadTheAnswersGoOutWithoutTheOdds() throws Exception {
        jacobs("Heel", NONE);
        check();
        store.write("nflverse-weekly-stats", "not a stats document");

        assertThat(chat("recommend_lineup", "{}"))
                .contains("RB: Josh Jacobs 12.5 🟡 Questionable").doesNotContain("coin flip");
        assertThat(chat("compare_players",
                "{\"first\":\"Josh Jacobs\",\"second\":\"Tank Bigsby\"}"))
                .contains("----- COMPARISON -----").doesNotContain("Jacobs is Questionable");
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

    @Test
    void aLateStarterOnlyAFreeAgentCanReplaceIsTextedOnce() throws Exception {
        jacobs("Ribs", LIMITED);
        league.kickingOff("GB", MONDAY_NIGHT).kickingOff("ATL", MONDAY_NIGHT);

        check();
        clock.advance(Duration.ofMinutes(5));
        checkRunner.runCheck();

        assertThat(textsAboutJacobs()).containsExactly("""
                🟡 <b>Start Josh Jacobs, but have a backup ready.</b>

                He's Questionable with a \
                rib injury and doesn't play until Monday night. Players like him usually play, \
                so I'd stick with him.

                I'd pick up Bijan Robinson, who also plays Monday. If Jacobs is ruled out, you \
                can still swap Robinson in.""");
        assertThat(chat("get_roster_move", "{\"player\":\"Josh Jacobs\",\"why\":true}"))
                .isEqualTo("He got in a limited practice. Since 2023, good fantasy players in "
                        + "that spot have played about 7 times out of 10.");
    }

    @Test
    void nothingIsTextedWhenTheBenchCanCover() {
        jacobs("Ribs", LIMITED);
        league.kickingOff("GB", MONDAY_NIGHT).kickingOff("ATL", MONDAY_NIGHT)
                .kickingOff("ARI", MONDAY_NIGHT).userRosters(RosterMoveLeague.WALLACE)
                .projecting(RosterMoveLeague.WALLACE, 70);

        check();

        assertThat(textsAboutJacobs()).isEmpty();
    }

    @Test
    void nothingIsTextedAfterAFullPracticeOrBeforeTheFinalReport() {
        league.kickingOff("GB", MONDAY_NIGHT).kickingOff("ATL", MONDAY_NIGHT);
        check();
        assertThat(textsAboutJacobs()).isEmpty();

        jacobs("Ribs", FULL);
        clock.advance(Duration.ofHours(1));
        check();
        assertThat(textsAboutJacobs()).isEmpty();
    }

    @Test
    void aFullPracticeStopsTheTextForALowScorerToo() {
        NflverseStubs.injuryReport(nflverse, NflverseStubs.listed(17, "PHI", "00-0038555", "RB",
                "Toe", "Questionable", FULL));
        league.injured(JACOBS, null).injured(RosterMoveLeague.BIGSBY, "Questionable")
                .userRosters(RosterMoveLeague.BIGSBY).lineup(6, RosterMoveLeague.BIGSBY)
                .nobodyRosters("8112").nobodyRosters("6813")
                .kickingOff("PHI", MONDAY_NIGHT).kickingOff("ATL", MONDAY_NIGHT);
        check();

        assertThat(texts()).noneMatch(text -> text.contains("Bigsby"));
    }

    @Test
    void nothingIsTextedWhenHeDoesNotPlayLate() {
        jacobs("Ribs", LIMITED);

        check();

        assertThat(textsAboutJacobs()).isEmpty();
    }

    @Test
    void theBackupTextTakesThePlaceOfTheStatusChangeAlert() {
        jacobs("Ribs", LIMITED);
        league.kickingOff("GB", MONDAY_NIGHT).kickingOff("ATL", MONDAY_NIGHT)
                .injured(JACOBS, null);
        check();

        league.injured(JACOBS, "Questionable");
        clock.advance(Duration.ofHours(1));
        check();

        assertThat(textsAboutJacobs()).singleElement().asString()
                .startsWith("🟡 <b>Start Josh Jacobs, but have a backup ready.</b>");
    }

    @Test
    void aStarterWhoNeedsNoBackupDoesNotUseUpTheBench() {
        bothOnMonday(FULL);
        league.userRosters(RosterMoveLeague.WALLACE).projecting(RosterMoveLeague.WALLACE, 70);

        check();

        assertThat(textsAbout("Cook")).isEmpty();
    }

    @Test
    void aFreeAgentAlreadySuggestedForOneStarterIsNotSuggestedForAnother() {
        bothOnMonday(LIMITED);
        league.injured(COOK, null);
        check();

        league.injured(COOK, "Questionable");
        clock.advance(Duration.ofHours(1));
        check();

        assertThat(textsAboutJacobs()).singleElement().asString().contains("Bijan Robinson");
        assertThat(textsAbout("Bijan Robinson")).hasSize(1);
    }

    private void bothOnMonday(String jacobsPracticed) {
        NflverseStubs.injuryReport(nflverse,
                NflverseStubs.listed(17, "GB", JACOBS_GSIS, "RB", "Ribs", "Questionable",
                        jacobsPracticed),
                NflverseStubs.listed(17, "BUF", COOK_GSIS, "RB", "Toe", "Questionable", LIMITED));
        league.injured(COOK, "Questionable").kickingOff("GB", MONDAY_NIGHT)
                .kickingOff("BUF", MONDAY_NIGHT).kickingOff("ATL", MONDAY_NIGHT)
                .kickingOff("ARI", MONDAY_NIGHT);
    }
}
