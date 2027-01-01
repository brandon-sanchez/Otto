package otto;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.MarketStubs;
import otto.harness.OutboundStubs;
import otto.harness.PlayoffLeague;
import otto.harness.WireSeamTest;
import otto.webhook.TelegramWebhook;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Asks about a trade of Derrick Henry for Ana's running back, in a season
 * the user makes the playoffs in about 6 times out of 10. The model writes
 * the trade answer, so what it was handed is what these check.
 */
class PlayoffTradeScenarioTest extends WireSeamTest {

    private static final int WEEK = 10;
    private static final int IN_THE_RACE = 1233;
    private static final int ANA = 3;

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private TelegramWebhook webhook;

    private static PlayoffLeague anasBackProjecting(double points) {
        return new PlayoffLeague(sleeper, WEEK, IN_THE_RACE).projecting(ANA, points);
    }

    private String askAbout(PlayoffLeague league) {
        return askAbout(league, false, 3000);
    }

    private String askAbout(PlayoffLeague league, boolean dynasty, int anasBackIsWorth) {
        clock.set(Instant.parse("2026-11-12T12:00:00Z"));
        league.stub();
        MarketStubs.fantasyCalcValues(fantasyCalc, dynasty, Map.of(PlayoffLeague.HENRY, 3000,
                PlayoffLeague.runningBack(ANA), anasBackIsWorth));
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        checkRunner.runCheck();
        llm.resetAll();
        OutboundStubs.llmCallsToolThenPhrases(llm, "evaluate_trade",
                "{\"manager\":\"Ana\",\"gets\":\"Runner 3\",\"gives\":\"Derrick Henry\"}",
                "The model's own words.");
        webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("Henry for Runner 3?"));
        return llm.findAll(postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH)))
                .getLast().getBodyAsString();
    }

    @Test
    void aTradeThatMovesTheOddsSaysSo() {
        assertThat(askAbout(anasBackProjecting(31))).contains("This helps you make the playoffs "
                + "too. You'd go from about 6 times out of 10 to 7.");
    }

    @Test
    void aTradeThatHurtsTheOddsSaysSo() {
        assertThat(askAbout(anasBackProjecting(2))).contains("This hurts your playoff chances "
                + "too. You'd go from about 6 times out of 10 to 5.");
    }

    @ParameterizedTest
    @CsvSource({
            "31, 3000, This helps you make the playoffs.",
            "2, 3000, This hurts your playoff chances.",
            "31, 6000, This helps you make the playoffs too.",
            "2, 1500, This hurts your playoff chances too.",
            "31, 1500, 'This helps you make the playoffs, though.'",
            "2, 6000, 'This hurts your playoff chances, though.'"})
    void theOddsAgreeOnlyWithAVerdictThatPointsTheirWay(double points, int worth,
            String sentence) {
        assertThat(askAbout(anasBackProjecting(points).dynasty(), true, worth))
                .contains(sentence + " You'd go from about 6 times out of 10 to ");
    }

    @Test
    void aTradeThatHardlyMovesTheOddsLeavesThemOut() {
        assertNoOdds(askAbout(anasBackProjecting(23)));
    }

    @Test
    void aTradeThatCanNoLongerBeMadeLeavesTheOddsOut() {
        assertNoOdds(askAbout(anasBackProjecting(31).setting("trade_deadline", 9)));
    }

    @Test
    void aLeagueTheOddsWereNotTestedOnLeavesThemOut() {
        assertNoOdds(askAbout(anasBackProjecting(31).setting("divisions", 2)));
    }

    @Test
    void aWeekThatWillNotLoadLeavesTheOddsOutOfTheTrade() {
        assertNoOdds(askAbout(anasBackProjecting(31).withoutTheScheduleFor(13)));
    }

    private static void assertNoOdds(String sent) {
        assertThat(sent).contains("yourRosterAfter").doesNotContain("You'd go from");
    }
}
