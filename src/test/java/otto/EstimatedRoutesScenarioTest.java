package otto;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.advice.EvidenceItem;
import otto.analytics.PlayerAnalytics;
import otto.check.CheckRunner;
import otto.harness.Fixtures;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.webhook.TelegramWebhook;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

class EstimatedRoutesScenarioTest extends WireSeamTest {

    private static final String FLOWERS = "9997";
    private static final String LIKELY = "8150";
    private static final String PLAYS = "nflverse/play-by-play-likely.csv";

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private PlayerAnalytics analytics;

    @Autowired
    private TelegramWebhook webhook;

    @BeforeEach
    void ravensSeasonPublished() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PLAYERS_PATH,
                "sleeper/players-nfl-likely.json", "players-v1");
        NflverseStubs.isaiahLikelysSeason(nflverse);
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
    }

    /** Brings each Ravens game's dropbacks up to a count, with throws nobody caught. */
    private void ravensDropBack(int times, String... moreGames) {
        String plays = Fixtures.read(PLAYS);
        plays(plays + Stream.concat(Stream.of("1,2026_01_CLE_BAL,BAL,CLE",
                        "2,2026_02_BAL_CIN,CIN,BAL", "4,2026_04_PIT_BAL,BAL,PIT",
                        "5,2026_05_BAL_HOU,HOU,BAL"), Stream.of(moreGames))
                .flatMap(game -> dropbacks(plays, game.split(","), times))
                .collect(Collectors.joining("\n", "", "\n")));
    }

    private static Stream<String> dropbacks(String plays, String[] game, int times) {
        long charted = plays.lines()
                .filter(line -> line.contains(game[1])
                        && (line.contains(",pass,") || line.contains("scrambles")))
                .count();
        String defense = game[2].equals("BAL") ? game[3] : game[2];
        return IntStream.range(0, times - (int) charted)
                .mapToObj(play -> "%d,%s,%s,%s,REG,%s,BAL,%s,60,pass,thrown away,1,0,0,0,0,,%s"
                        .formatted(1000 + play, game[1], game[2], game[3], game[0], defense,
                                "00-0034796,,,,,0,2026"));
    }

    private void plays(String csv) {
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.PBP_2026_PATH))
                .willReturn(aResponse().withBody(csv)));
    }

    private Map<String, String> evidence(String id, String playerId, String name,
            String position) {
        List<EvidenceItem> items = analytics.forWeek(OptionalInt.of(6), clock.instant())
                .about(playerId, name, position, "BAL").evidence();
        return items.stream().filter(item -> item.id().equals(id)).findFirst()
                .orElseThrow(() -> new AssertionError("no " + id + " in " + items)).facts();
    }

    @Test
    void aStartingReceiversRoutesAndRatesAreEstimated() {
        ravensDropBack(40);
        feeds.updateIfDue();

        assertThat(evidence("estimated-routes-" + FLOWERS, FLOWERS, "Zay Flowers", "WR"))
                .containsEntry("routes", "about 39 a game (estimated)")
                .containsEntry("targetsPerRoute", "about 0.27 (estimated)")
                .containsEntry("yardsPerRoute", "about 1.9 (estimated)")
                .containsEntry("sample", "4 games")
                .hasEntrySatisfying("howEstimated",
                        words -> assertThat(words).contains("stayed in to block"));
    }

    @Test
    void aPartTimeTightEndsRoutesAreARange() {
        ravensDropBack(30);
        feeds.updateIfDue();

        assertThat(evidence("estimated-routes-" + LIKELY, LIKELY, "Isaiah Likely", "TE"))
                .containsEntry("routes", "about 19 to 26 a game (estimated)")
                .containsEntry("targetsPerRoute", "about 0.22 to 0.29 (estimated)")
                .containsEntry("yardsPerRoute", "about 1.6 to 2.1 (estimated)");
    }

    @Test
    void aPlayerWithTooSmallARoleHasNoEstimate() {
        ravensDropBack(20);
        feeds.updateIfDue();

        assertThat(evidence("unknown-" + LIKELY, LIKELY, "Isaiah Likely", "TE"))
                .containsEntry("estimatedRoutes", "unknown: he is on the field for too few pass "
                        + "plays for the estimate to be close");
    }

    @Test
    void withoutThePlayByPlayHisRoutesAreUnknown() {
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.PBP_RELEASE_PATH))
                .willReturn(aResponse().withStatus(503)));
        feeds.updateIfDue();

        assertThat(evidence("unknown-" + LIKELY, LIKELY, "Isaiah Likely", "TE"))
                .containsEntry("estimatedRoutes", "unknown: Otto has no snap counts, targets "
                        + "and play-by-play stored together for his games");
    }

    @Test
    void beforeTheSeasonLastYearsRoutesAreNotGiven() {
        NflverseStubs.beforeAnyGameIsPlayed(nflverse);
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_2025_PATH))
                .willReturn(aResponse().withBody(Fixtures.read(
                        "nflverse/stats-player-week-likely.csv").replace("2026", "2025"))));
        feeds.updateIfDue();

        assertThat(evidence("unknown-" + LIKELY, LIKELY, "Isaiah Likely", "TE"))
                .containsEntry("estimatedRoutes", "unknown: no game of this season is final yet, "
                        + "and Otto doesn't estimate his role from last season");
    }

    @Test
    void aChatAnswerAboutTprrIsHeldToCallingItAnEstimate() {
        ravensDropBack(40);
        checkRunner.runCheck();
        feeds.updateIfDue();
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.telegramOk(telegram);
        String plain = "Isaiah Likely draws about 0.20 targets per route.";
        String labelled = "Isaiah Likely draws an estimated 0.20 targets per route, on about 28 "
                + "routes a game.";
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_player_stats",
                "{\"player\":\"Isaiah Likely\",\"asked\":\"TPRR\"}", "Here you go.");
        OutboundStubs.llmAdvises(llm, answer(plain), answer(labelled));

        webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("what's Likely's TPRR?"));

        llm.verify(2, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("legalMoves"))
                .withRequestBody(containing("about 0.20 (estimated)")));
        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing(labelled)));
    }

    @Test
    void theLastFourOfFiveGamesGiveARangeEvenForAStarter() {
        ravensDropBack(40, "3,2026_03_BAL_CIN,CIN,BAL");
        addWeek3(NflverseStubs.SCHEDULE_PATH, "nflverse/games-likely.csv", "2026_02_BAL_CIN,",
                line -> line.replace("2026_02_BAL_CIN,2026,REG,2,2026-09-20",
                        "2026_03_BAL_CIN,2026,REG,3,2026-09-27"));
        addWeek3(NflverseStubs.STATS_2026_PATH, "nflverse/stats-player-week-likely.csv",
                "2026,2,REG,BAL", line -> line.replace("2026,2,REG,BAL", "2026,3,REG,BAL"));
        addWeek3(NflverseStubs.SNAPS_2026_PATH, "nflverse/snap-counts-likely.csv",
                "2026_02_BAL_CIN", line -> line.replace("2026_02_BAL_CIN", "2026_03_BAL_CIN")
                        .replace(",REG,2,", ",REG,3,"));
        checkRunner.runCheck();
        feeds.updateIfDue();
        llm.resetAll();
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_player_stats",
                "{\"player\":\"Isaiah Likely\",\"lastGames\":4,\"asked\":\"routes\"}", "Here.");

        webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("Likely's routes lately?"));

        llm.verify(postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(matching("(?s).*about \\d+ to \\d+ a game \\(estimated\\).*")));
    }

    private static void addWeek3(String path, String fixture, String week2,
            UnaryOperator<String> moved) {
        String csv = Fixtures.read(fixture);
        nflverse.stubFor(get(urlEqualTo(path)).willReturn(aResponse().withBody(csv.lines()
                .filter(line -> line.contains(week2))
                .map(moved)
                .collect(Collectors.joining("\n", csv.stripTrailing() + "\n", "\n")))));
    }

    @Test
    void aSingleWeekGivesARangeOfRoutesAndNoRate() {
        ravensDropBack(40);
        checkRunner.runCheck();
        feeds.updateIfDue();
        llm.resetAll();
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_player_stats",
                "{\"player\":\"Isaiah Likely\",\"week\":5,\"asked\":\"routes\"}", "Here you go.");

        webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("Likely's routes in week 5?"));

        llm.verify(postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("about 29 to 39 (estimated)"))
                .withRequestBody(containing("one game has too few routes for a rate")));
    }

    private static String answer(String message) {
        return """
                {"message": %s, "move": null, "players": ["%s"], "claims": []}
                """.formatted(OutboundStubs.jsonString(message), LIKELY);
    }
}
