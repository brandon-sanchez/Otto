package otto;

import java.time.Duration;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.DefenseVersusPositionBuilder;
import otto.nflverse.NflverseFeedService;
import otto.storage.JsonStore;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.notContaining;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Player analysis by chat: a comparison of two players and the latest
 * news on any player.
 */
class PlayerAnalysisScenarioTest extends WireSeamTest {

    private static final String REASON = "Josh Jacobs gets 92% of his team's carries, and James "
            + "Cook gets 59% of his.";

    private static final String JACOBS_OVER_COOK = "----- COMPARISON -----\n"
            + "Josh Jacobs: <b>16.5</b>\nJames Cook: <b>13.0</b>\n\n"
            + "Start <b>Josh Jacobs</b> over James Cook, +3.5 points";

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private DefenseVersusPositionBuilder defenseBuilder;

    @Autowired
    private TelegramWebhook webhook;

    @Autowired
    private JsonStore store;

    /**
     * Everything an analysis question reads: a stored Snapshot, the
     * nflverse feeds, and the nightly defense-versus-position table.
     * The Alert traffic from the Check is not what these scenarios
     * observe, so the LLM and Telegram journals reset before the Ask.
     */
    private void aWeekOfDataOnDisk() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PROJECTIONS_PATH,
                "sleeper/projections-edge.json", "projections-v1");
        SleeperStubs.stubNews(sleeper, "5850", "sleeper/news-5850.json");
        SleeperStubs.stubNews(sleeper, "8138", "sleeper/news-8138.json");
        SleeperStubs.stubNews(sleeper, "4046", "sleeper/news-4046.json");
        NflverseStubs.healthy(nflverse);
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert about the bench edge.");

        checkRunner.runCheck();
        feeds.updateIfDue();
        defenseBuilder.build();

        llm.resetAll();
        telegram.resetRequests();
        sleeper.resetRequests();
    }

    private void ask(String text) {
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage(text)))
                .isEqualTo(WebhookResult.OK);
    }

    private void modelCalls(String tool, String arguments, String phrase) {
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmCallsToolThenPhrases(llm, tool, arguments, phrase);
    }

    private void modelCompares(String first, String second, String reason) {
        modelCalls("compare_players", "{\"first\":\"%s\",\"second\":\"%s\"}".formatted(first,
                second), "Unchecked words.");
        OutboundStubs.llmAdvises(llm, """
                {"message": %s, "move": null, "players": [], "claims": []}
                """.formatted(OutboundStubs.jsonString(reason)));
    }

    private static void theUserReads(String text) {
        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing(OutboundStubs.jsonString(text))));
    }

    @Test
    void aComparisonCarriesProjectionsMatchupStatusAndNewsForBothPlayers() {
        aWeekOfDataOnDisk();
        modelCompares("Josh Jacobs", "James Cook", REASON);

        ask("Jacobs or Cook this week?");

        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("legalMoves"))
                // Projections in league scoring, and the edge between them.
                .withRequestBody(containing("16.5"))
                .withRequestBody(containing("13.0"))
                .withRequestBody(containing("+3.5"))
                // Matchup context from the defense-versus-position table.
                .withRequestBody(containing("DET"))
                .withRequestBody(containing("32.5"))
                // Status and role, joined to nflverse through the id map.
                .withRequestBody(containing("ACTIVE"))
                .withRequestBody(containing("RB1"))
                // Recent news for both players.
                .withRequestBody(containing("Full go for Week 2"))
                .withRequestBody(containing("Limited Wednesday with ankle"))
                // Never Sleeper's or nflverse's own pre-computed points.
                .withRequestBody(notContaining("99.9")));

        theUserReads(JACOBS_OVER_COOK + "\n\n" + REASON);
    }

    @Test
    void aComparisonWhoseReasonFailsItsChecksStillGivesTheCall() {
        aWeekOfDataOnDisk();
        modelCompares("Josh Jacobs", "James Cook", "Josh Jacobs gets 88% of the carries.");

        ask("Jacobs or Cook this week?");

        theUserReads(JACOBS_OVER_COOK);
    }

    @Test
    void aGapInsideTheEdgeThresholdIsCalledACoinFlip() {
        aWeekOfDataOnDisk();
        String reason = "Bijan Robinson and Josh Jacobs project about the same.";
        modelCompares("Josh Jacobs", "Bijan Robinson", reason);

        ask("Jacobs or Bijan?");

        theUserReads("----- COMPARISON -----\nJosh Jacobs: <b>16.5</b>\n"
                + "Bijan Robinson: <b>16.0</b>\n\nIt's a coin flip, but I'd lean <b>Josh "
                + "Jacobs</b> over Bijan Robinson.\n\n" + reason);
    }

    @Test
    void aByeSettlesAComparisonEvenForAPlayerNobodyRosters() {
        aWeekOfDataOnDisk();
        modelCompares("Josh Jacobs", "Puka Nacua", REASON);

        ask("Jacobs or Nacua?");

        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing("💤 BYE"))
                .withRequestBody(containing("Start <b>Josh Jacobs</b>, because Puka Nacua can't "
                        + "play this week.")));
        llm.verify(0, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("legalMoves")));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "2026-09-20T18:00:00Z | Josh Jacobs | Saquon Barkley's game has already started, so it's "
                + "too late to move him. You can still start <b>Josh Jacobs</b> if you have an "
                + "open spot.",
        "2026-09-21T12:00:00Z | James Cook | Both of their games have already started, so it's "
                + "too late to swap them."})
    void aPlayerWhoseGameHasStartedIsNeverTheOneToStart(Instant now, String other, String call) {
        aWeekOfDataOnDisk();
        clock.set(now);
        modelCompares("Saquon Barkley", other, REASON);

        ask("Barkley or " + other + "?");

        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing(call))
                .withRequestBody(notContaining("Start <b>")));
        llm.verify(0, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("legalMoves")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"nflverse-weekly-stats", "nflverse-depth-charts",
        "nflverse-player-ids", "defense-versus-position"})
    void aComparisonStillGivesTheCallWhenAStoredDocumentIsDamaged(String document) {
        aWeekOfDataOnDisk();
        store.write(document, "not a document");
        modelCompares("Josh Jacobs", "James Cook", "Unsupported 12345.");

        ask("Jacobs or Cook?");

        theUserReads(JACOBS_OVER_COOK);
    }

    @Test
    void aComparisonOfTwoPlayersWhoCannotPlayPicksNeither() {
        aWeekOfDataOnDisk();
        modelCompares("Puka Nacua", "Mike Evans", REASON);

        ask("Nacua or Evans?");

        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing("Neither of them can play this week."))
                .withRequestBody(notContaining("Start <b>")));
    }

    @Test
    void aComparisonWithoutAProjectionSaysItCannotPriceTheGap() {
        aWeekOfDataOnDisk();
        modelCompares("Josh Jacobs", "Jalen Reagor", REASON);

        ask("Jacobs or Reagor?");

        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing("Jalen Reagor: no projection"))
                .withRequestBody(containing("I have no projection for Jalen Reagor this week, "
                        + "so I cannot price the gap."))
                .withRequestBody(notContaining("Jalen Reagor is unknown"))
                .withRequestBody(notContaining("Start <b>")));
    }

    @Test
    void aComparisonWithoutTheDefenseTableStillAnswersAndSaysWhatItCannotSee() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PROJECTIONS_PATH,
                "sleeper/projections-edge.json", "projections-v1");
        SleeperStubs.stubNews(sleeper, "5850", "sleeper/news-5850.json");
        SleeperStubs.stubNews(sleeper, "8138", "sleeper/news-8138.json");
        NflverseStubs.healthy(nflverse);
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_RELEASE_PATH))
                .willReturn(aResponse().withStatus(503)));
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        checkRunner.runCheck();
        feeds.updateIfDue();
        defenseBuilder.build();
        llm.resetAll();
        telegram.resetRequests();

        String reason = "Josh Jacobs has the better projection, and I can't see how either "
                + "defense treats running backs.";
        modelCompares("Josh Jacobs", "James Cook", reason);

        ask("Jacobs or Cook?");

        // The projections and the news still answer the question; the
        // missing matchup is named, never quietly skipped.
        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("16.5"))
                .withRequestBody(containing("unknown: "))
                .withRequestBody(containing("can't rank NYJ's fantasy points allowed per game")));
        theUserReads(JACOBS_OVER_COOK + "\n\n" + reason);
    }

    @Test
    void playerNewsIsAlwaysFetchedLive() {
        aWeekOfDataOnDisk();
        modelCalls("get_player_news", "{\"player\":\"Patrick Mahomes\"}",
                "Mahomes has no designation for Week 2.");

        ask("any news on Mahomes?");
        // The canned tool-call sequence is a scenario on the fake model
        // server; rearm it so the second question routes to the tool too.
        llm.resetScenarios();
        ask("and now?");

        // News is the one source with no cache: two questions, two reads.
        sleeper.verify(2, getRequestedFor(urlPathEqualTo("/players/nfl/4046/news")));
        llm.verify(2, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("No designation for Week 2")));
    }

    @Test
    void playerNewsRefreshesTheDirectoryWhenAnExactNameIsMissing() {
        aWeekOfDataOnDisk();
        sleeper.stubFor(get(urlEqualTo(SleeperStubs.PLAYERS_PATH))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withHeader("ETag", "\"players-v2\"")
                        .withBody("""
                                {
                                  "7564": {
                                    "full_name": "Ja'Marr Chase",
                                    "position": "WR",
                                    "team": "CIN",
                                    "status": "Active",
                                    "injury_status": null
                                  }
                                }
                                """)));
        SleeperStubs.stubNews(sleeper, "7564", "sleeper/news-7564.json");
        modelCalls("get_player_news", "{\"player\":\"Ja'Marr Chase\"}",
                "Chase is ready for Week 2.");

        ask("What's the latest news on Ja'Marr Chase");

        sleeper.verify(1, getRequestedFor(urlEqualTo(SleeperStubs.PLAYERS_PATH)));
        sleeper.verify(1, getRequestedFor(urlPathEqualTo("/players/nfl/7564/news")));
        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("Ready for Week 2")));
        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing("Chase is ready for Week 2.")));
    }

    @Test
    void playerNewsNamesADirectoryRefreshFailureInsteadOfBlamingTheName() {
        aWeekOfDataOnDisk();
        sleeper.stubFor(get(urlEqualTo(SleeperStubs.PLAYERS_PATH))
                .willReturn(aResponse().withStatus(503)));
        modelCalls("get_player_news", "{\"player\":\"Ja'Marr Chase\"}",
                "I cannot refresh the player directory right now.");

        ask("What's the latest news on Ja'Marr Chase");

        sleeper.verify(1, getRequestedFor(urlEqualTo(SleeperStubs.PLAYERS_PATH)));
        sleeper.verify(0, getRequestedFor(urlPathEqualTo("/players/nfl/7564/news")));
        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("cannot refresh the player directory")));
    }

    @Test
    void otherToolsReadCachedDataUntilTheCadenceIntervalPasses() {
        aWeekOfDataOnDisk();
        modelCalls("get_league_settings", "{}", "Superflex, full PPR.");

        ask("what are my league settings?");

        // The Check polled the league document moments ago and nothing
        // can be fresher than the Freshness Ceiling, so the Ask spends no
        // request at all.
        sleeper.verify(0, getRequestedFor(urlEqualTo(SleeperStubs.LEAGUE_PATH)));

        // Once the cached copy ages past the cadence interval, the tool
        // goes back to the wire.
        clock.advance(Duration.ofSeconds(61));
        llm.resetAll();
        modelCalls("get_league_settings", "{}", "Superflex, full PPR.");
        ask("and again?");

        sleeper.verify(1, getRequestedFor(urlEqualTo(SleeperStubs.LEAGUE_PATH)));
    }
}
