package otto;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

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

/**
 * Asks how a week was won or lost, with real plays from the end of the 2026 season
 * and made-up lineups. The user's side of week 16 scored 131.48 and Sam's 135.48.
 */
class WeekRecapScenarioTest extends WireSeamTest {

    private static final Instant WEDNESDAY = Instant.parse("2026-12-30T17:00:00Z");
    private static final Instant MONDAY_MORNING = Instant.parse("2026-12-28T15:00:00Z");
    private static final Instant SUNDAY_NIGHT = Instant.parse("2026-12-28T04:50:00Z");
    private static final List<String> MINE = List.of("Cam Ward", "Alvin Kamara", "Jahmyr Gibbs",
            "Jaxon Smith-Njigba", "Quentin Johnston", "Travis Kelce", "Blake Corum",
            "Jerry Jeudy", "Jacoby Brissett");
    private static final List<String> SAMS = List.of("Jared Goff", "Rhamondre Stevenson",
            "Quinshon Judkins", "DJ Moore", "George Pickens", "Tyler Warren", "Justin Jefferson",
            "Aaron Jones", "Baker Mayfield");
    private static final double[] EIGHT_LOWER = {90, 95, 100, 105, 110, 115, 120, 125, 140, 150};
    private static final double[] TWO_LOWER = {90, 95, 140, 145, 150, 155, 160, 165, 170, 175};
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private TelegramWebhook webhook;

    private PlayedSeason season(Instant now) {
        clock.set(now);
        return new PlayedSeason(sleeper, nflverse, now.isBefore(WEDNESDAY) ? 16 : 17, now);
    }

    private static List<String> without(List<String> lineup, String out, String in) {
        List<String> changed = new ArrayList<>(lineup);
        changed.set(changed.indexOf(out), in);
        return changed;
    }

    private void open(PlayedSeason season) {
        season.stub();
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        feeds.updateIfDue();
        checkRunner.runCheck();
    }

    private String ask(Integer week, boolean why) throws Exception {
        return ask("{\"week\":%s,\"why\":%s}".formatted(week, why));
    }

    private String worstBeat(boolean why) throws Exception {
        return ask("{\"worstBeat\":true,\"why\":%s}".formatted(why));
    }

    private String ask(String arguments) throws Exception {
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.llmCallsToolThenPhrases(llm, "explain_matchup_result",
                arguments, "The model's own words.");
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("How did I lose?")))
                .isEqualTo(WebhookResult.OK);
        String body = telegram.findAll(postRequestedFor(
                urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))).getLast().getBodyAsString();
        return JSON.readTree(body).path("text").asText();
    }

    @Test
    void aCloseLossNamesTheOnePlayThatFlipsIt() throws Exception {
        open(season(WEDNESDAY).against(16, MINE, SAMS).others(16, EIGHT_LOWER));

        assertThat(ask(null, false)).isEqualTo("""
                <b>You lost by 4, and one play did it.</b>

                DJ Moore caught a 46-yard touchdown with 1:17 left, and that gave Sam 11.6 points.

                You got unlucky too. Quentin Johnston scored, but a penalty took it back and cost \
                you about 7.

                I wouldn't change anything though. You'd have beaten 8 of the other 10 teams last \
                week.""");
        assertThat(ask(null, true)).isEqualTo("""
                Your biggest plays:
                Smith-Njigba, 29-yard TD: 9.9
                Kamara, 24-yard TD: 9.4
                Gibbs, 20-yard TD: 8.0

                Sam's biggest plays:
                Moore, 46-yard TD: 11.6
                Pickens, 13-yard TD: 8.3
                Warren, 12-yard TD: 8.2

                Warren scored after his game was already decided, so I wouldn't expect that every \
                week.""");
    }

    @Test
    void aGameWithoutItsPlaysYetIsNamed() throws Exception {
        open(season(MONDAY_MORNING).against(16, MINE,
                without(SAMS, "DJ Moore", "DK Metcalf")));

        assertThat(ask(null, false)).isEqualTo("""
                <b>I'm still missing Monday night's game.</b>

                So far the play that hurt you most was George Pickens' 13-yard touchdown, which \
                gave Sam 8.3 points.

                Ask me again tomorrow and I'll have the rest.""");
    }

    @Test
    void twoGamesWithoutTheirPlaysAreBothNamed() throws Exception {
        open(season(WEDNESDAY).against(16, MINE, SAMS).others(16, EIGHT_LOWER)
                .withoutPlays("2026_16_BUF_DEN").withoutPlays("2026_16_JAX_DAL"));

        assertThat(ask(null, false)).isEqualTo("""
                <b>I'm still missing Friday's and Sunday night's games.</b>

                So far the play that hurt you most was Tyler Warren's 12-yard touchdown, which \
                gave Sam 8.2 points.

                That should've been in by now, so I can't tell you when I'll have the rest.""");
    }

    @Test
    void aCloseWinIsToldFromTheWinnersSide() throws Exception {
        open(season(WEDNESDAY).against(16, SAMS, MINE).others(16, EIGHT_LOWER));

        assertThat(ask(null, false)).isEqualTo("""
                <b>You won by 4, and one play did it.</b>

                DJ Moore caught a 46-yard touchdown with 1:17 left, and that gave you 11.6 points.

                You got lucky too. Quentin Johnston scored for Sam, but a penalty took it back \
                and cost them about 7.

                It was a good score too. You'd have beaten 8 of the other 10 teams last week.""");
    }

    @Test
    void aWinWithALowScoreIsNotCalledAGoodWeek() throws Exception {
        open(season(WEDNESDAY).against(16, without(SAMS, "DJ Moore", "DK Metcalf"),
                without(MINE, "Jahmyr Gibbs", "Tre Tucker")).others(16, TWO_LOWER));

        assertThat(ask(null, false)).isEqualTo("""
                <b>You won by 21.3, and it wasn't just one play.</b>

                Your biggest play was George Pickens' 13-yard touchdown. It gave you 8.3 points, \
                but you'd have won without it.

                You got lucky too. Quentin Johnston scored for Sam, but a penalty took it back \
                and cost them about 7.

                I wouldn't read too much into it though. You'd only have beaten 2 of the other 10 \
                teams last week.""");
    }

    @Test
    void aBiggerLossIsNotPinnedOnOnePlay() throws Exception {
        open(season(WEDNESDAY).against(16, without(MINE, "Jahmyr Gibbs", "Tre Tucker"), SAMS)
                .others(16, TWO_LOWER));

        assertThat(ask(null, false)).startsWith("""
                <b>You lost by 26.6, and it wasn't just one play.</b>

                The play that hurt you most was DJ Moore's 46-yard touchdown. It gave Sam 11.6 \
                points, but you'd have lost without it too.""").endsWith("""
                It was a low score though. You'd only have beaten 2 of the other 10 teams last \
                week, so I'd look at who you're starting.""");
    }

    @Test
    void aBlowoutNamesThePlayerWhoDidTheMost() throws Exception {
        open(season(WEDNESDAY).against(16, without(without(MINE, "Jahmyr Gibbs", "0"),
                "Quentin Johnston", "0"), SAMS).others(16, 100, 101, 102, 103, 104, 105, 106,
                        107, 108, 109));

        assertThat(ask(null, false)).isEqualTo("""
                <b>You lost by 43.8, and no single play would've saved you.</b>

                George Pickens did the most for Sam with 31.3 points.

                It was a low score though. You'd have lost to every other team last week, so I'd \
                look at who you're starting.""");
    }

    @Test
    void aKickerOrDefenseIsNamedAndLeftOutOfThePlays() throws Exception {
        open(season(WEDNESDAY).against(16, without(without(MINE, "Jahmyr Gibbs", "0"),
                "Quentin Johnston", "0"), without(without(SAMS, "Aaron Jones", "BUF"),
                "Justin Jefferson", "9990")).player("9990", "Jake Bates", "K", "DET")
                .bonus(16, "BUF", 33).bonus(16, "9990", 9));

        assertThat(ask(null, false)).contains("The Bills defense did the most for Sam with 33 "
                + "points.");
        assertThat(ask(null, true)).endsWith("Kickers and defenses aren't in there, because I "
                + "only see plays with the ball.");
    }

    @Test
    void pointsNoPlayExplainsAreOwnedUpTo() throws Exception {
        open(season(WEDNESDAY).against(16, MINE, SAMS).bonus(16, "Travis Kelce", 3));

        assertThat(ask(null, true)).endsWith("The plays don't quite add up to what Travis Kelce "
                + "scored. They're off by 3, which could be a bonus or a stat correction.");
    }

    @Test
    void aTieIsATie() throws Exception {
        open(season(WEDNESDAY).against(16, MINE, SAMS).bonus(16, "Cam Ward", 4));

        assertThat(ask(null, false)).startsWith("""
                <b>You tied with Sam.</b>

                Your biggest play was Jaxon Smith-Njigba's 29-yard touchdown, which gave you 9.9 \
                points.""");
    }

    @Test
    void aManagersNameIsEscaped() throws Exception {
        open(season(WEDNESDAY).against(16, MINE, SAMS).named("Bob <3"));

        assertThat(ask(null, false)).contains("gave Bob &lt;3 11.6 points");
        assertThat(ask(null, true)).contains("Bob &lt;3's biggest plays:");
    }

    @Test
    void aManagersNameIsEscapedOnceInTheHeadline() throws Exception {
        open(season(WEDNESDAY).against(16, MINE, SAMS).named("Bob <3").bonus(16, "Cam Ward", 4));

        assertThat(ask(null, false)).startsWith("<b>You tied with Bob &lt;3.</b>");
    }

    @Test
    void aWeekThatIsNotOverGetsNoAnswer() throws Exception {
        open(season(WEDNESDAY).against(16, MINE, SAMS));

        assertThat(ask(17, false)).isEqualTo("The model's own words.");
    }

    @Test
    void lastWeekIsTheWeekBeforeUntilMondayComes() throws Exception {
        PlayedSeason season = season(SUNDAY_NIGHT).against(15, SAMS, MINE)
                .others(15, EIGHT_LOWER).against(16, MINE, SAMS);
        open(season);
        assertThat(ask(null, false)).startsWith("<b>You lost by 14.5,")
                .endsWith("You'd have beaten 5 of the other 10 teams last week.");
        String stillPlaying = "<b>I'm still missing Sunday night's and Monday night's games.</b>";
        assertThat(ask(16, false)).startsWith(stillPlaying);

        clock.set(Instant.parse("2026-12-28T05:10:00Z"));
        assertThat(ask(null, false)).startsWith(stillPlaying);
    }

    @Test
    void aKickerStillToPlayKeepsTheResultOpen() throws Exception {
        open(season(MONDAY_MORNING).player("9990", "Jake Bates", "K", "DET")
                .against(16, without(MINE, "Jahmyr Gibbs", "Tre Tucker"),
                        without(without(SAMS, "DJ Moore", "DK Metcalf"), "Jared Goff", "9990")));

        assertThat(ask(null, false)).startsWith("<b>I'm still missing Monday night's game.</b>");
    }

    @Test
    void aStarterTradedSinceIsStillMissedFromTheTeamHePlayedFor() throws Exception {
        open(season(WEDNESDAY).traded("DJ Moore", "NYG").against(16, MINE, SAMS)
                .others(16, EIGHT_LOWER).withoutPlays("2026_16_BUF_DEN"));

        assertThat(ask(null, false)).startsWith("<b>I'm still missing Friday's game.</b>");
    }

    @Test
    void aFullbackIsNamedAndNotTakenForAKicker() throws Exception {
        open(season(WEDNESDAY).player("1379", "Kyle Juszczyk", "FB", "SF")
                .against(16, without(without(MINE, "Jahmyr Gibbs", "0"), "Quentin Johnston", "0"),
                        without(SAMS, "Aaron Jones", "1379")).bonus(16, "1379", 32));

        assertThat(ask(null, false))
                .contains("Kyle Juszczyk did the most for Sam with 32 points.");
        assertThat(ask(null, true)).endsWith("I couldn't find any plays for Kyle Juszczyk.");
    }

    @Test
    void aStarterNobodyCanNameIsNotCalledAKicker() throws Exception {
        open(season(WEDNESDAY).against(16, without(without(MINE, "Jahmyr Gibbs", "0"),
                "Quentin Johnston", "0"), without(SAMS, "Aaron Jones", "8887"))
                .bonus(16, "8887", 32));

        assertThat(ask(null, false))
                .contains("A player I can't name did the most for Sam with 32 points.");
        assertThat(ask(null, true)).endsWith("I couldn't find any plays for one of the starters.");
    }

    @Test
    void aDefensivePlayersPointsAreNotCalledACorrection() throws Exception {
        PlayedSeason season = season(WEDNESDAY).player("8888", "Zack Baun", "LB", "PHI")
                .against(16, without(MINE, "Jerry Jeudy", "8888"), SAMS).bonus(16, "8888", 25);
        open(season);

        assertThat(ask(null, true)).endsWith("Defensive players aren't in there, because I only "
                + "see plays with the ball.");
    }

    @Test
    void everyKindOfStarterWithoutPlaysIsOwnedUpTo() throws Exception {
        open(season(WEDNESDAY).player("8888", "Zack Baun", "LB", "PHI")
                .against(16, without(MINE, "Jerry Jeudy", "8888"),
                        without(SAMS, "Aaron Jones", "BUF"))
                .bonus(16, "8888", 25).bonus(16, "BUF", 9));

        assertThat(ask(null, true)).endsWith("Kickers, defenses and defensive players aren't in "
                + "there, because I only see plays with the ball.");
    }

    @Test
    void aScoreTheCommissionerSetIsTheOneThatCounts() throws Exception {
        open(season(WEDNESDAY).against(16, MINE, SAMS).others(16, EIGHT_LOWER)
                .commissionerSets(16, 145));

        assertThat(ask(null, false)).isEqualTo("""
                <b>You won by 9.5 because your commissioner changed a score.</b>

                Your players scored 131.5 and Sam's scored 135.5.

                It was a good score too. You'd have beaten 9 of the other 10 teams last week.""");
        assertThat(ask(null, true)).endsWith("Your commissioner changed your score to 145.");
    }

    @Test
    void aSetScoreThatChangesNothingIsOnlyMentionedAfterThePlays() throws Exception {
        open(season(WEDNESDAY).against(16, MINE, SAMS).others(16, EIGHT_LOWER)
                .commissionerSets(16, 130));

        assertThat(ask(null, false)).startsWith("<b>You lost by 5.5, and one play did it.</b>");
        assertThat(ask(null, true)).endsWith("Your commissioner changed your score to 130, and "
                + "your players scored 131.5.");
    }

    @Test
    void theFirstOfTwoPlayoffWeeksIsNotAWinOrALoss() throws Exception {
        PlayedSeason season = season(Instant.parse("2026-12-23T17:00:00Z")).playoffRounds(2, 15)
                .against(15, SAMS, MINE).against(16, MINE, SAMS);
        open(season);

        assertThat(ask(null, false)).isEqualTo("""
                <b>You're 14.5 behind Sam after the first of two weeks.</b>

                So far the play that hurt you most was Jahmyr Gibbs' 57-yard touchdown run, which \
                gave Sam 11.7 points.

                Both weeks count in this round, so ask me again when the second one's over.""");
    }

    @Test
    void aTwoWeekPlayoffRoundIsDecidedByBothWeeks() throws Exception {
        PlayedSeason season = season(WEDNESDAY).playoffRounds(2, 15)
                .against(15, SAMS, MINE).others(15, EIGHT_LOWER)
                .against(16, MINE, SAMS).others(16, EIGHT_LOWER);
        open(season);

        String lost = """
                <b>You lost by 18.5 over two weeks, and it wasn't just one play.</b>

                The play that hurt you most was Jahmyr Gibbs' 57-yard touchdown run. It gave Sam \
                11.7 points, but you'd have lost without it too.

                You got unlucky too. Quentin Johnston scored, but a penalty took it back and cost \
                you about 7.

                I wouldn't change anything though. You'd have beaten 7 of the other 10 teams over \
                the last two weeks.""";
        assertThat(ask(null, false)).isEqualTo(lost);
        assertThat(ask(15, false)).isEqualTo(lost);
        assertThat(ask(null, true)).startsWith("""
                Your biggest plays:
                Smith-Njigba, 29-yard TD: 9.9""").contains("""
                Sam's biggest plays:
                Gibbs, 57-yard TD: 11.7
                Moore, 46-yard TD: 11.6""");
        assertThat(worstBeat(false)).startsWith("""
                <b>Weeks 15 and 16 were your worst beat.</b>

                You lost to Sam by 18.5, but you'd have beaten 7 of the other 10 teams over the \
                last two weeks.""");
    }

    @Test
    void onlyTheFinalIsTwoWeeksWhenTheLeagueSaysSo() throws Exception {
        open(season(WEDNESDAY).playoffRounds(1, 14).against(15, MINE, SAMS)
                .against(16, MINE, SAMS));

        assertThat(ask(15, false)).startsWith("<b>You won by 14.5, ");
        assertThat(ask(16, false))
                .startsWith("<b>You're 4 behind Sam after the first of two weeks.</b>");
    }

    @Test
    void theWorstBeatIsTheLossThatWouldHaveBeatenMostTeams() throws Exception {
        open(season(WEDNESDAY)
                .against(14, MINE, SAMS).others(14, 1, 2, 3, 4, 5, 600, 600, 600, 600, 600)
                .against(15, MINE, SAMS).others(15, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .against(16, MINE, SAMS).others(16, EIGHT_LOWER));

        assertThat(worstBeat(false)).isEqualTo("""
                <b>Week 16 was your worst beat.</b>

                You lost to Sam by 4, but you'd have beaten 8 of the other 10 teams last week.

                DJ Moore caught a 46-yard touchdown with 1:17 left, and that gave Sam 11.6 \
                points.""");
        assertThat(worstBeat(true)).startsWith("Your biggest plays:\nSmith-Njigba, 29-yard TD");
    }

    @Test
    void aSeasonOfDeservedLossesHasNoBadBeat() throws Exception {
        open(season(WEDNESDAY).against(16, MINE, SAMS).others(16, TWO_LOWER));

        assertThat(worstBeat(false)).isEqualTo("""
                <b>You haven't had a bad beat this year.</b>

                The closest you came was week 16. You lost to Sam by 4, and you'd only have \
                beaten 2 of the other 10 teams last week.""");
    }

    @Test
    void anUnbeatenSeasonSaysSo() throws Exception {
        open(season(WEDNESDAY).against(16, SAMS, MINE).others(16, TWO_LOWER));

        assertThat(worstBeat(false)).isEqualTo("<b>You haven't lost this year.</b>");
    }
}
