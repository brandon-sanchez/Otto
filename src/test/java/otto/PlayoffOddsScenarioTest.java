package otto;

import java.time.Instant;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.OutboundStubs;
import otto.harness.PlayoffLeague;
import otto.harness.WireSeamTest;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/** Asks whether the user makes the playoffs, in seasons with a whole schedule behind them. */
class PlayoffOddsScenarioTest extends WireSeamTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final int IN_THE_RACE = 1233;
    private static final int A_LONG_SHOT = 9;
    private static final int ONE_GAME_OUT = 48;
    private static final int COIN_FLIP = 1;
    private static final int NEARLY_SAFE = 5;

    private static final String THE_ODDS = "<b>Probably. You make it about 6 times out of 10.</b>";

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private TelegramWebhook webhook;

    private static PlayoffLeague week(int week, long luck) {
        return new PlayoffLeague(sleeper, week, luck);
    }

    private static PlayoffLeague week12(long luck) {
        return week(12, luck);
    }

    private void open(PlayoffLeague league) {
        clock.set(Instant.parse("2026-11-26T12:00:00Z"));
        league.stub();
        fantasyCalc(29.0);
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        checkRunner.runCheck();
    }

    private static void fantasyCalc(double henrysAge) {
        fantasyCalc.stubFor(get(urlPathEqualTo("/values/current")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody("""
                        [{"player": {"sleeperId": "%s", "position": "RB", "maybeAge": %s},
                          "value": 2400},
                         {"player": {"sleeperId": "4046", "position": "QB", "maybeAge": 30.9},
                          "value": 6000}]""".formatted(PlayoffLeague.HENRY, henrysAge))));
    }

    private String answer() throws Exception {
        return ask(false);
    }

    private String why() throws Exception {
        return ask(true);
    }

    private String ask(boolean why) throws Exception {
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_playoff_odds",
                "{\"why\":%s}".formatted(why), "The model's own words.");
        assertThat(webhook.handle(WEBHOOK_SECRET,
                OutboundStubs.textMessage("Am I making the playoffs?")))
                .isEqualTo(WebhookResult.OK);
        return JSON.readTree(telegram.findAll(
                        postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH)))
                .getLast().getBodyAsString()).path("text").asText();
    }

    @Test
    void theOddsNameTheGameThatMattersMost() throws Exception {
        open(week(10, IN_THE_RACE));

        assertThat(answer()).isEqualTo("""
                <b>Probably. You make it about 6 times out of 10.</b>

                This week against Sam is the big one. Win and you're up to about 8 out of 10. \
                Lose and it's closer to 5.""");
        assertThat(why()).isEqualTo("I played out the rest of your schedule 10,000 times, and "
                + "you finished in the top 6 in about 6,400 of them.");
    }

    @Test
    void askingAgainGivesTheSameOdds() throws Exception {
        open(week(10, IN_THE_RACE));

        assertThat(answer()).isEqualTo(answer());
    }

    @Test
    void aDynastyLongShotIsToldWhoToSell() throws Exception {
        open(week12(A_LONG_SHOT).dynasty());

        assertThat(answer()).isEqualTo("""
                <b>It's not looking good. You make it about 1 time out of 10.</b>

                I'd start thinking about next year. Derrick Henry could help someone who's \
                trying to win now, so see what you can get for him before your trade deadline.""");
    }

    @Test
    void aLeagueWithDivisionsGetsTheStandingsInstead() throws Exception {
        open(week12(ONE_GAME_OUT).setting("divisions", 2));

        assertThat(answer()).isEqualTo("""
                <b>I can't give you good odds in this league.</b>

                It has divisions, and I haven't tested my odds on leagues like that yet.

                You're one game out of the last spot with three to play though, so you're still \
                in it.""");
        assertThat(why()).isEqualTo("Winning a division can get a team in with a worse record "
                + "than yours, and my odds only look at wins and points.");
    }

    @ParameterizedTest
    @CsvSource({"best_ball, It's best ball", "league_average_match, It gives everyone an extra "
            + "win or loss every week", "start_week, It started after week 1"})
    void otherLeaguesTheOddsWereNotTestedOnSaySo(String setting, String different)
            throws Exception {
        PlayoffLeague league = week12(ONE_GAME_OUT);
        open(setting.equals("start_week") ? league.setting(setting, 2) : league.setting(setting, 1));

        assertThat(answer()).startsWith("<b>I can't give you good odds in this league.</b>\n\n")
                .contains(different + ", and I haven't tested my odds on leagues like that yet.");
    }

    @Test
    void aLineupSpotOttoCannotProjectSaysSo() throws Exception {
        open(week12(ONE_GAME_OUT).withSlot("IDP_FLEX"));

        assertThat(answer()).contains("It has lineup spots most leagues don't");
    }

    @Test
    void anOddNumberOfTeamsSaysSo() throws Exception {
        open(new PlayoffLeague(sleeper, 12, ONE_GAME_OUT, 11));

        assertThat(answer()).contains("It has an odd number of teams");
    }

    @Test
    void aResultTheCommissionerChangedStopsTheOdds() throws Exception {
        open(week12(ONE_GAME_OUT).withAResultTheCommissionerChanged());

        assertThat(answer()).startsWith("<b>I can't give you good odds in this league.</b>\n\n"
                + "Some of the wins and losses don't match the scores I see, so my numbers would "
                + "be off.\n\nYou're ");
    }

    @Test
    void aWeekSleeperWillNotAnswerForLeavesTheStandings() throws Exception {
        open(week12(ONE_GAME_OUT).withoutTheScheduleFor(13));

        assertThat(answer()).isEqualTo("""
                <b>I can't work out your odds right now.</b>

                I couldn't get everything I need from Sleeper.

                You're one game out of the last spot with three to play though, so you're still \
                in it.

                Ask me again in a few minutes.""");
    }

    @Test
    void aRedraftLongShotIsToldToTakeChances() throws Exception {
        open(week12(A_LONG_SHOT));

        assertThat(answer()).startsWith("<b>It's not looking good. You make it about 1 time out "
                + "of 10.</b>\n\n").endsWith("\n\nYou need wins right away, so I'd take some "
                + "chances. Go for players who can help you this week, not ones you'd have to "
                + "wait on.").doesNotContain("next year");
    }

    @Test
    void sellingIsNotSuggestedOnceTradesAreClosed() throws Exception {
        open(week12(A_LONG_SHOT).dynasty().setting("trade_deadline", 11));

        assertThat(answer()).endsWith("I'd start thinking about next year. You can't trade "
                + "anymore, so I'd use your open spots on young players you could keep.");
    }

    @Test
    void theDeadlineWeekIsTheTimeToSell() throws Exception {
        open(week12(A_LONG_SHOT).dynasty().setting("trade_deadline", 12));

        assertThat(answer()).endsWith("so see what you can get for him before trades close this "
                + "week.");
    }

    @Test
    void aLeagueWithNoDeadlineNamesNone() throws Exception {
        open(week12(A_LONG_SHOT).dynasty().setting("trade_deadline", 99));

        assertThat(answer()).endsWith("so see what you can get for him.");
    }

    @Test
    void nobodyIsNamedWhenTheUserStartsNoOlderPlayer() throws Exception {
        open(week12(A_LONG_SHOT).dynasty());
        fantasyCalc(24.0);

        assertThat(answer()).endsWith("I'd start thinking about next year. Before your trade "
                + "deadline, see who'd give you someone younger for a player you won't need by "
                + "then.");
    }

    @Test
    void anEvenChanceIsNotCalledProbable() throws Exception {
        open(week12(COIN_FLIP));

        assertThat(answer()).startsWith("<b>It's a coin flip. You make it about 5 times out of "
                + "10.</b>");
    }

    @Test
    void nearCertaintyIsNotPutInTenths() throws Exception {
        open(week12(NEARLY_SAFE));

        assertThat(answer()).startsWith("<b>Almost certainly. You make it more than 19 times out "
                + "of 20.</b>").contains("You're 8-3 and two and a half games ahead of "
                + "the first team out, with three to play.");
    }

    @Test
    void theWeekUnderwayIsNotCountedYet() throws Exception {
        open(week(10, IN_THE_RACE).kickingOffAt(Instant.parse("2026-11-26T01:00:00Z")));

        assertThat(answer()).startsWith(THE_ODDS)
                .endsWith("\n\nI'm not counting this week's games until they're all done.");
    }

    @Test
    void aTeamNobodyCanCatchHasClinched() throws Exception {
        open(week12(ONE_GAME_OUT).scoring(PlayoffLeague.USER, 250));

        assertThat(answer()).isEqualTo("<b>You're in. You've clinched a playoff spot.</b>\n\n"
                + "You're still playing for your seed though, so keep starting your best "
                + "lineup.");
        assertThat(why()).isEqualTo("Even if you lose out, fewer than 6 teams can catch you.");
    }

    @Test
    void aTeamThatCannotCatchUpIsOut() throws Exception {
        open(week12(ONE_GAME_OUT).scoring(PlayoffLeague.USER, 20));

        assertThat(answer()).isEqualTo("<b>You can't make the playoffs anymore.</b>\n\nYou can "
                + "still ruin someone else's season though, so keep setting your lineup.");
        assertThat(why()).isEqualTo("Even if you win out, at least 6 teams already have more "
                + "wins than you'd end up with.");
    }

    @Test
    void twoWeeksAreTooFewToSay() throws Exception {
        open(week(3, ONE_GAME_OUT));

        assertThat(answer()).startsWith("<b>It's too early for me to say.</b>\n\nYou're ")
                .endsWith(", and two games don't tell me enough yet.\n\nAsk me again after week "
                        + "3.");
    }

    @Test
    void nobodyHasPlayedBeforeTheSeason() throws Exception {
        open(week(1, ONE_GAME_OUT));

        assertThat(answer()).isEqualTo("<b>It's too early for me to say.</b>\n\nNobody in your "
                + "league has played a game yet.\n\nAsk me again after week 3.");
    }

    @Test
    void aLeagueThatHasNotDraftedSaysSo() throws Exception {
        open(week(1, ONE_GAME_OUT).status("pre_draft").seasonType("off"));

        assertThat(answer()).isEqualTo("<b>Your league hasn't drafted yet.</b>\n\nAsk me again "
                + "after week 3 and I can give you real odds.");
    }

    @Test
    void aSpotForEveryTeamNeedsNoOdds() throws Exception {
        open(week12(ONE_GAME_OUT).setting("playoff_teams", 12));

        assertThat(answer()).isEqualTo("<b>You're in. Everyone in your league makes the "
                + "playoffs.</b>\n\nYou're only playing for your seed, so keep starting your best "
                + "lineup.");
    }

    @Test
    void theOddsWaitForLastWeeksScores() throws Exception {
        open(week12(ONE_GAME_OUT).withLastWeekUncounted());

        assertThat(answer()).isEqualTo("<b>I'm still waiting on week 11's scores.</b>\n\nSleeper "
                + "hasn't added them to your league's standings yet, and I need those first.\n\n"
                + "Ask me again in a few hours.");
    }

    @Test
    void theFinalIsNamedOnceTheSeasonIsOver() throws Exception {
        open(week(17, IN_THE_RACE).status("post_season")
                .playoffGame(1, 0, PlayoffLeague.USER, 4, PlayoffLeague.USER)
                .playoffGame(2, 0, PlayoffLeague.USER, 5, PlayoffLeague.USER)
                .playoffGame(3, 1, PlayoffLeague.USER, PlayoffLeague.SAM, 0));

        assertThat(answer()).isEqualTo("<b>You're in the final.</b>\n\nYou're up against Sam, so "
                + "ask me who to start and I'll go through your lineup.");
    }

    @Test
    void aGameForThirdPlaceSaysSo() throws Exception {
        open(week(17, IN_THE_RACE)
                .playoffGame(2, 0, PlayoffLeague.USER, 5, 5)
                .playoffGame(3, 3, PlayoffLeague.USER, PlayoffLeague.SAM, 0));

        assertThat(answer()).startsWith("<b>You're playing for 3rd place.</b>");
    }

    @Test
    void theChampionIsToldSo() throws Exception {
        open(week(18, IN_THE_RACE)
                .playoffGame(3, 1, PlayoffLeague.USER, PlayoffLeague.SAM, PlayoffLeague.USER));

        assertThat(answer()).isEqualTo("<b>You won your league!</b>\n\nYou beat Sam in your last "
                + "game.");
    }

    @Test
    void losingTheFinalIsSecond() throws Exception {
        open(week(18, IN_THE_RACE)
                .playoffGame(3, 1, PlayoffLeague.USER, PlayoffLeague.SAM, PlayoffLeague.SAM));

        assertThat(answer()).isEqualTo("<b>You made the playoffs and finished 2nd.</b>\n\nSam "
                + "beat you in your last game.");
    }

    @Test
    void aLossWithNothingLeftToPlayForIsTheEnd() throws Exception {
        open(week(16, IN_THE_RACE)
                .playoffGame(1, 0, PlayoffLeague.USER, PlayoffLeague.SAM, PlayoffLeague.SAM));

        assertThat(answer()).isEqualTo("<b>You made the playoffs, but you're out.</b>\n\nSam "
                + "knocked you out.");
    }

    @Test
    void theNextOpponentIsUnknownUntilTheOtherGameEnds() throws Exception {
        open(week(16, IN_THE_RACE)
                .playoffGame(1, 0, PlayoffLeague.USER, 4, PlayoffLeague.USER)
                .playoffGame(2, 0, PlayoffLeague.USER, 0, 0));

        assertThat(answer()).isEqualTo("<b>You made the playoffs, and you're still in it.</b>\n\n"
                + "I don't know who you play next yet.");
    }

    @Test
    void missingThePlayoffsSaysHowClose() throws Exception {
        open(week(17, ONE_GAME_OUT).scoring(PlayoffLeague.USER, 20)
                .playoffGame(1, 0, 3, 4, 3)
                .playoffGame(1, 0, 5, 6, 5)
                .playoffGame(2, 0, PlayoffLeague.SAM, 3, PlayoffLeague.SAM)
                .playoffGame(2, 0, 7, 5, 5));

        assertThat(answer()).startsWith("<b>You missed the playoffs this year.</b>\n\nYou "
                + "finished 0-14, ").endsWith(" games behind the last team in.");
        assertThat(why()).startsWith("The top 6 got in. You were 12th of 12 teams, with 280.0 "
                + "points.");
    }

    @Test
    void missingOutInALeagueWithDivisionsIsNotMeasuredAgainstTheStandings() throws Exception {
        open(week(17, ONE_GAME_OUT).scoring(PlayoffLeague.USER, 20).setting("divisions", 2)
                .playoffGame(1, 0, 3, 4, 3)
                .playoffGame(1, 0, 5, 6, 5)
                .playoffGame(2, 0, PlayoffLeague.SAM, 3, PlayoffLeague.SAM)
                .playoffGame(2, 0, 7, 5, 5));

        assertThat(answer()).isEqualTo("<b>You missed the playoffs this year.</b>\n\nYou "
                + "finished 0-14.");
        assertThat(why()).isEqualTo("Your league has divisions, so the best records don't always "
                + "get in. You were 12th of 12 teams, with 280.0 points.");
    }

    @Test
    void anUndrawnBracketLeavesTheFinish() throws Exception {
        open(week(15, ONE_GAME_OUT));

        assertThat(answer()).startsWith("<b>The regular season is over.</b>\n\nYou finished ")
                .endsWith(" of 12 teams. I can't see your playoff bracket yet, so I can't say "
                        + "more than that.");
    }

    @Test
    void aLeagueThatStartsLaterHasNotStartedYet() throws Exception {
        open(new PlayoffLeague(sleeper, 3, ONE_GAME_OUT).beforeItsFirstGame()
                .setting("start_week", 5));

        assertThat(answer()).isEqualTo("<b>Your league hasn't started yet.</b>\n\nIts first "
                + "games are in week 5.\n\nAsk me again after week 5 and I'll tell you where you "
                + "stand.");
        assertThat(why()).isEqualTo("I can't give you odds even then. I've only tested them on "
                + "leagues that start in week 1.");
    }

    @Test
    void aLeagueThatStartsThisWeekHasNotStartedUntilTheFirstKickoff() throws Exception {
        open(week(5, ONE_GAME_OUT).beforeItsFirstGame().setting("start_week", 5));

        assertThat(answer()).startsWith("<b>Your league hasn't started yet.</b>");
    }

    @Test
    void aLeagueInItsFirstGamesHasStarted() throws Exception {
        open(week(5, ONE_GAME_OUT).beforeItsFirstGame().setting("start_week", 5)
                .kickingOffAt(Instant.parse("2026-11-26T01:00:00Z")));

        assertThat(answer()).isEqualTo("<b>I can't give you good odds in this league.</b>\n\n"
                + "It started after week 1, and I haven't tested my odds on leagues like that "
                + "yet.");
    }

    @Test
    void aLateLeagueWaitsForItsOwnFirstWeeksScores() throws Exception {
        open(week(6, ONE_GAME_OUT).beforeItsFirstGame().setting("start_week", 5));

        assertThat(answer()).startsWith("<b>I'm still waiting on week 5's scores.</b>");
    }

    @Test
    void aLeagueYetToDraftIsNotPromisedOddsItCannotHave() throws Exception {
        open(week(1, ONE_GAME_OUT).status("pre_draft").setting("start_week", 5));

        assertThat(answer()).isEqualTo("<b>Your league hasn't drafted yet.</b>\n\nAsk me again "
                + "once your season's going and I'll tell you where you stand.");
    }

    @ParameterizedTest
    @CsvSource({"11, off, in_season", "11, off, complete", "12, off, complete"})
    void theChampionIsToldSoOnceTheSeasonIsOver(int teams, String seasonType, String status)
            throws Exception {
        open(new PlayoffLeague(sleeper, 17, IN_THE_RACE, teams).seasonType(seasonType)
                .status(status)
                .playoffGame(3, 1, PlayoffLeague.USER, PlayoffLeague.SAM, PlayoffLeague.USER));

        assertThat(answer()).startsWith("<b>You won your league!</b>");
    }

    @Test
    void aDecidedPlayoffGameCountsMoreThanAMissingRecord() throws Exception {
        open(week(16, IN_THE_RACE).withLastWeekUncounted()
                .playoffGame(1, 0, PlayoffLeague.USER, PlayoffLeague.SAM, PlayoffLeague.SAM));

        assertThat(answer()).startsWith("<b>You made the playoffs, but you're out.</b>");
    }

    @Test
    void aBracketWithoutItsTeamsLeavesTheFinish() throws Exception {
        open(week(15, NEARLY_SAFE)
                .playoffGame(1, 0, 0, 0, 0).playoffGame(1, 0, 0, 0, 0)
                .playoffGame(2, 0, 3, 0, 0).playoffGame(2, 0, 4, 0, 0)
                .openPlayoffGame(3, 1, "w", 3, 4));

        assertThat(answer()).startsWith("<b>The regular season is over.</b>\n\nYou finished ");
    }

    @Test
    void aSemifinalLoserStillPlaysForThird() throws Exception {
        open(week(17, IN_THE_RACE).setting("playoff_teams", 4)
                .playoffGame(1, 0, PlayoffLeague.USER, PlayoffLeague.SAM, PlayoffLeague.SAM)
                .playoffGame(1, 0, 3, 4, 0)
                .openPlayoffGame(2, 1, "w", 1, 2)
                .openPlayoffGame(2, 3, "l", 1, 2));

        assertThat(answer()).isEqualTo("<b>You're playing for 3rd place.</b>\n\nI don't know who "
                + "you play next yet.");
    }

    @Test
    void aLoserIsOutWhenTheGamesLeftAreForOtherTeams() throws Exception {
        open(week(16, IN_THE_RACE).setting("playoff_teams", 5)
                .playoffGame(1, 0, PlayoffLeague.USER, PlayoffLeague.SAM, PlayoffLeague.SAM)
                .playoffGame(2, 0, 3, PlayoffLeague.SAM, 0)
                .playoffGame(2, 0, 4, 5, 0)
                .openPlayoffGame(3, 1, "w", 2, 3)
                .openPlayoffGame(3, 3, "l", 2, 3));

        assertThat(answer()).startsWith("<b>You made the playoffs, but you're out.</b>");
    }

    @Test
    void aLoserIsNotCalledOutWhenTheNextRoundIsNotSet() throws Exception {
        open(week(16, IN_THE_RACE)
                .playoffGame(1, 0, PlayoffLeague.USER, PlayoffLeague.SAM, PlayoffLeague.SAM)
                .playoffGame(1, 0, 3, 4, 0)
                .playoffGame(2, 0, 5, 0, 0)
                .playoffGame(2, 0, 6, 0, 0)
                .playoffGame(2, 5, 0, 0, 0));

        assertThat(answer()).isEqualTo("<b>You can't win the title this year.</b>\n\nSam beat you, "
                + "and I can't tell yet if you have another game.\n\nAsk me again once your "
                + "league's next round is set.");
    }

    @Test
    void aTeamPlayingOnAfterALossIsNotStillInIt() throws Exception {
        open(week(16, IN_THE_RACE).setting("playoff_teams", 8)
                .playoffGame(1, 0, PlayoffLeague.USER, PlayoffLeague.SAM, PlayoffLeague.SAM)
                .playoffGame(1, 0, 3, 4, 4)
                .playoffGame(2, 0, PlayoffLeague.USER, 3, 0));

        assertThat(answer()).startsWith("<b>You can't win the title this year, but you're still "
                + "playing.</b>\n\nYou're up against Ana");
    }

    @Test
    void anOpponentsNameNeverEndsInTwoPeriods() throws Exception {
        open(week(17, IN_THE_RACE).naming(PlayoffLeague.SAM, "Sam Jr.")
                .playoffGame(3, 1, PlayoffLeague.USER, PlayoffLeague.SAM, 0));

        assertThat(answer()).isEqualTo("<b>You're in the final.</b>\n\nYou're up against Sam "
                + "Jr., so ask me who to start and I'll go through your lineup.");
    }
}
