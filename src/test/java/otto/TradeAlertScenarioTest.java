package otto;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.alerts.MuteStore;
import otto.check.CheckRunner;
import otto.events.EventLog;
import otto.harness.Fixtures;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.storage.OttoJson;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A trade in the league reaches the user as who receives what and what a
 * trade calculator says about it, both written by code from the recorded
 * Sleeper transaction and the market values of the league's format.
 *
 * <p>The league is the trade scenario's week-12 league: SenorMustache
 * (the user), GridironGoblin and WaiverWizard hold full rosters, and
 * SenorMustache sits 4th of 12, so a 2027 1st of theirs falls late in
 * its round. FantasyCalc's dynasty list prices a late 2027 1st only as a
 * plain 2027 1st, at 2,892.
 */
class TradeAlertScenarioTest extends WireSeamTest {

    /** The Tuesday of week 12, half an hour after the trades complete. */
    private static final Instant WEEK_12 = Instant.parse("2026-11-24T18:00:00Z");

    private static final String TRANSACTIONS_12 = SleeperStubs.LEAGUE_PATH + "/transactions/12";
    private static final String TRANSACTIONS_11 = SleeperStubs.LEAGUE_PATH + "/transactions/11";

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private EventLog eventLog;

    @Autowired
    private MuteStore muteStore;

    private void week12League(String leagueFixture) {
        clock.set(WEEK_12);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PLAYERS_PATH,
                "sleeper/players-nfl-league.json", "players-v1");
        SleeperStubs.stubJson(sleeper, SleeperStubs.LEAGUE_PATH, leagueFixture, "league-v1");
        SleeperStubs.stubJson(sleeper, SleeperStubs.ROSTERS_PATH,
                "sleeper/rosters-trade.json", "rosters-v1");
        SleeperStubs.stubJson(sleeper, SleeperStubs.USERS_PATH,
                "sleeper/users-league.json", "users-v1");
        SleeperStubs.stubJson(sleeper, SleeperStubs.STATE_PATH,
                "sleeper/state-nfl-week12.json", "state-v1");
        for (int week = 12; week <= 14; week++) {
            SleeperStubs.stubJson(sleeper, "/v1/projections/nfl/regular/2026/" + week,
                    "sleeper/projections-trade.json", "projections-w" + week);
            SleeperStubs.stubJson(sleeper, "/scores/nfl/regular/2026/" + week,
                    "sleeper/scores-trade-w" + week + ".json", "scores-w" + week);
        }
        SleeperStubs.stubJson(sleeper, TRANSACTIONS_12, "sleeper/transactions-none.json",
                "transactions-v1");
        SleeperStubs.stubJson(sleeper, TRANSACTIONS_11, "sleeper/transactions-none.json",
                "transactions-w11");
        fantasyCalcAnswers(false, "fantasycalc/values-trade-redraft.json");
        fantasyCalcAnswers(true, "fantasycalc/values-trade-dynasty.json");
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "A quiet week.");
        checkRunner.runCheck();
        telegram.resetRequests();
    }

    private static void fantasyCalcAnswers(boolean dynasty, String fixture) {
        fantasyCalc.stubFor(get(urlPathEqualTo("/values/current"))
                .withQueryParam("isDynasty", equalTo(String.valueOf(dynasty)))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(Fixtures.read(fixture))));
    }

    /** The next Check a minute later, which reads the trade. */
    private void checkAfter(String rostersFixture, String transactionsFixture) {
        clock.advance(Duration.ofSeconds(61));
        SleeperStubs.stubJson(sleeper, SleeperStubs.ROSTERS_PATH, rostersFixture, "rosters-v2");
        SleeperStubs.stubJson(sleeper, TRANSACTIONS_12, transactionsFixture, "transactions-v2");
        checkRunner.runCheck();
    }

    /** Every message sent with Alert buttons under it, as Telegram received them. */
    private static List<JsonNode> alertsSent() {
        return telegram.findAll(postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH)))
                .stream()
                .map(LoggedRequest::getBodyAsString)
                .map(TradeAlertScenarioTest::json)
                .filter(body -> body.has("reply_markup"))
                .toList();
    }

    /**
     * The trade Alerts sent. A trade can leave a lineup slot empty, and the
     * Alert about that is another message.
     */
    private static List<String> sentTexts() {
        return alertsSent().stream().map(body -> body.path("text").asText())
                .filter(text -> text.startsWith("🔁"))
                .toList();
    }

    private static JsonNode json(String body) {
        try {
            return OttoJson.MAPPER.readTree(body);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * SenorMustache gets QB Depth 05 (4,400) for Dallas Goedert (4,572)
     * and their late 2027 1st (2,892), so GridironGoblin receives 7,464
     * and is ahead by 3,064.
     */
    private static final String TWO_TEAM_SUMMARY = """
            🔁 <b>Trade Alert</b>

            <b>SenorMustache</b> receives:
            • QB Depth 05

            <b>GridironGoblin</b> receives:
            • Dallas Goedert
            • 2027 1st-round pick

            Trade calculator favors <b>GridironGoblin</b> by <b>+3,064</b> (7,464 vs 4,400)""";

    @Test
    void aTwoTeamTradeWithAPickListsEachSideAndWhoTheCalculatorFavors() {
        week12League("sleeper/league-dynasty.json");

        checkAfter("sleeper/rosters-after-two-team-trade.json",
                "sleeper/transactions-two-team-trade.json");

        // The model answered with prose rather than checked advice, so the
        // code-written part goes out alone.
        assertThat(sentTexts()).containsExactly(TWO_TEAM_SUMMARY);
        assertThat(eventLog.contains("alert:trade:1220000000000000001")).isTrue();
        llm.verify(postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("need-team1-qb"))
                .withRequestBody(containing("moves ahead of Jordan Love at QB")));
    }

    @Test
    void checkedReasoningGoesUnderTheSummary() {
        week12League("sleeper/league-dynasty.json");
        OutboundStubs.llmAdvisesOn(llm, "need-team1-qb", """
                {"message": "SenorMustache gets a starting QB in QB Depth 05, who moves ahead \
                of Jordan Love.",
                 "move": null,
                 "players": ["91005", "8135"],
                 "claims": [{"text": "QB Depth 05 moves ahead of Jordan Love at QB",
                             "evidence": ["player-91005"]}],
                 "comparisons": []}""");

        checkAfter("sleeper/rosters-after-two-team-trade.json",
                "sleeper/transactions-two-team-trade.json");

        assertThat(sentTexts()).containsExactly(TWO_TEAM_SUMMARY + "\n\n"
                + "SenorMustache gets a starting QB in QB Depth 05, who moves ahead of Jordan "
                + "Love.");
    }

    @Test
    void aTradeTheModelCannotExplainStillSendsTheSummary() {
        week12League("sleeper/league-dynasty.json");
        llm.resetAll();
        OutboundStubs.llmRefuses(llm);

        checkAfter("sleeper/rosters-after-two-team-trade.json",
                "sleeper/transactions-two-team-trade.json");

        assertThat(sentTexts()).containsExactly(TWO_TEAM_SUMMARY);
    }

    /**
     * SenorMustache sends Mike Evans (1,808) to GridironGoblin, who sends
     * RB Depth 08 (2,800) to WaiverWizard, who sends SenorMustache's own
     * 2028 1st (2,254) back to them. WaiverWizard nets the most: 546.
     */
    @Test
    void aThreeTeamTradeListsEveryTeamAndWhatEachSent() {
        week12League("sleeper/league-dynasty.json");

        checkAfter("sleeper/rosters-after-three-team-trade.json",
                "sleeper/transactions-three-team-trade.json");

        assertThat(sentTexts()).containsExactly("""
                🔁 <b>Trade Alert</b>

                <b>SenorMustache</b> receives:
                • 2028 1st-round pick, originally SenorMustache's

                <b>GridironGoblin</b> receives:
                • Mike Evans

                <b>WaiverWizard</b> receives:
                • RB Depth 08

                Trade calculator favors <b>WaiverWizard</b> by <b>+546</b> (2,800 received vs \
                2,254 sent)""");
    }

    /** A redraft market prices no rookie pick, so the calculator names it and calls no winner. */
    @Test
    void aPieceWithNoMarketValueIsNamedAndNoWinnerIsCalled() {
        week12League("sleeper/league-in-season.json");

        checkAfter("sleeper/rosters-after-two-team-trade.json",
                "sleeper/transactions-two-team-trade.json");

        assertThat(sentTexts()).singleElement().asString().endsWith(
                "Trade calculator has no value for 2027 1st-round pick, so it can't say who "
                        + "the trade favors");
    }

    /** The market prices no FAAB, so a trade for money is listed in full and called by no one. */
    @Test
    void faabInATradeIsListedAndNoWinnerIsCalled() {
        week12League("sleeper/league-dynasty.json");

        checkAfter("sleeper/rosters-after-faab-trade.json",
                "sleeper/transactions-faab-trade.json");

        assertThat(sentTexts()).containsExactly("""
                🔁 <b>Trade Alert</b>

                <b>SenorMustache</b> receives:
                • QB Depth 05

                <b>GridironGoblin</b> receives:
                • $40 FAAB

                Trade calculator has no value for $40 FAAB, so it can't say who the trade \
                favors""");
    }

    @Test
    void aMutedTradeClassStaysQuiet() {
        week12League("sleeper/league-dynasty.json");
        muteStore.mute("class:trade", clock.instant());

        checkAfter("sleeper/rosters-after-two-team-trade.json",
                "sleeper/transactions-two-team-trade.json");

        assertThat(sentTexts()).isEmpty();
    }
}
