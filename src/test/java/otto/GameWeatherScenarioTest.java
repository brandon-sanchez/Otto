package otto;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.advice.EvidenceItem;
import otto.analytics.PlayerAnalytics;
import otto.check.CheckRunner;
import otto.harness.Fixtures;
import otto.harness.NflverseStubs;
import otto.harness.OpenMeteoStubs;
import otto.harness.OpenMeteoStubs.Place;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.weather.GameWeatherRefresh;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Week 2 of 2026 on its Sunday morning, 8 a.m. Eastern. Nine games are
 * outdoors in the next day, in schedule order: Ravens, Bears, Patriots,
 * Jets, Buccaneers, Titans, Broncos, 49ers and Chiefs at home.
 */
class GameWeatherScenarioTest extends WireSeamTest {

    private static final String SCHEDULE = "nflverse/games-week-2-ahead.csv";

    private static final Instant SUNDAY_MORNING = Instant.parse("2026-09-20T12:00:00Z");

    private static final int JETS = 3;
    private static final int BRONCOS = 6;
    private static final int CHIEFS = 8;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private GameWeatherRefresh refresh;

    @Autowired
    private PlayerAnalytics analytics;

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private TelegramWebhook webhook;

    private final List<Place> places = Stream.generate(Place::new).limit(9).toList();

    @BeforeEach
    void weekTwosSunday() {
        SleeperStubs.healthyInSeason(sleeper);
        NflverseStubs.healthy(nflverse);
        schedule(UnaryOperator.identity());
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        clock.set(SUNDAY_MORNING);
        places.get(JETS)
                .with("wind_speed_10m", 80.0, "2026-09-20T17:00:00Z", "2026-09-20T21:00:00Z")
                .with("wind_speed_10m", 36.0, "2026-09-20T18:00:00Z")
                .with("wind_gusts_10m", 56.0, "2026-09-20T19:00:00Z");
        places.get(CHIEFS)
                .with("rain", 5.0, "2026-09-21T01:00:00Z", "2026-09-21T02:00:00Z")
                .with("showers", 2.0, "2026-09-21T01:00:00Z", "2026-09-21T02:00:00Z");
    }

    private void schedule(UnaryOperator<String> change) {
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.SCHEDULE_PATH)).willReturn(aResponse()
                .withBody(change.apply(Fixtures.read(SCHEDULE)))));
    }

    private String refreshed() {
        feeds.updateIfDue();
        OpenMeteoStubs.forecasts(openMeteo, clock.instant(), places);
        return refresh.refresh();
    }

    private List<EvidenceItem> evidence(String id, String name, String position, String team) {
        return analytics.forWeek(OptionalInt.of(2), clock.instant())
                .about(id, name, position, team).evidence();
    }

    private Map<String, String> unknowns(String id, String name, String position, String team) {
        return evidence(id, name, position, team).stream()
                .filter(item -> item.id().equals("unknown-" + id))
                .findFirst().map(EvidenceItem::facts).orElseGet(Map::of);
    }

    private Map<String, String> weather(String id, String name, String position, String team) {
        return evidence(id, name, position, team).stream()
                .filter(item -> item.id().equals("game-weather-" + id))
                .findFirst().map(EvidenceItem::facts).orElseGet(Map::of);
    }

    private void ask() {
        checkRunner.runCheck();
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_game_outlook", "{}", "Unchecked words.");
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage(
                "will weather affect any of my games?"))).isEqualTo(WebhookResult.OK);
    }

    private static void theUserReads(String text) {
        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing(text.stripTrailing().replace("\n", "\\n"))));
    }

    @Test
    void theUserReadsOnlyTheWeatherThatMatters() {
        refreshed();

        ask();

        theUserReads("""
                <b>Weather to plan for</b>
                Packers at Jets: 22 mph wind, gusting to 35 mph
                Colts at Chiefs: 0.6 inches of rain during the game
                Forecast by Open-Meteo.com, Sun Sep 20, 8:00 AM ET
                """);
    }

    @Test
    void aPlayersBundleHoldsTheWeatherWithItsSourceAndAge() {
        refreshed();

        assertThat(evidence("8112", "Garrett Wilson", "WR", "NYJ"))
                .filteredOn(item -> item.id().equals("game-weather-8112"))
                .singleElement().satisfies(item -> {
                    assertThat(item.facts()).isEqualTo(
                            Map.of("wind", "22 mph wind, gusting to 35 mph"));
                    assertThat(item.source()).isEqualTo("open-meteo");
                    assertThat(item.retrievedAt()).isEqualTo(SUNDAY_MORNING);
                });
        assertThat(weather("3678", "Harrison Butker", "K", "KC"))
                .isEqualTo(Map.of("rain", "0.6 inches of rain during the game"));
    }

    @Test
    void snowAndExtremeColdMatter() {
        places.get(BRONCOS)
                .with("temperature_2m", -8.0, "2026-09-20T22:00:00Z")
                .with("snowfall", 2.0, "2026-09-20T21:00:00Z", "2026-09-20T22:00:00Z",
                        "2026-09-20T23:00:00Z");
        refreshed();

        assertThat(weather("9758", "C.J. Stroud", "QB", "DEN")).isEqualTo(Map.of(
                "snow", "2.4 inches of snow during the game",
                "cold", "as cold as 18°F"));
    }

    @Test
    void mildWeatherAndGamesIndoorsAddNothing() {
        refreshed();

        assertThat(weather("6794", "Justin Jefferson", "WR", "MIN")).isEmpty();
        assertThat(unknowns("6794", "Justin Jefferson", "WR", "MIN"))
                .doesNotContainKey("gameWeather");
        assertThat(weather("6786", "CeeDee Lamb", "WR", "DAL")).isEmpty();
        assertThat(unknowns("6786", "CeeDee Lamb", "WR", "DAL"))
                .doesNotContainKey("gameWeather");
    }

    @Test
    void oneRequestCoversEveryOutdoorGame() {
        assertThat(refreshed()).isEqualTo("9 of 9 outdoor games");

        openMeteo.verify(1, anyRequestedFor(anyUrl()));
        openMeteo.verify(getRequestedFor(urlPathEqualTo(OpenMeteoStubs.FORECAST_PATH))
                .withQueryParam("latitude", equalTo(
                        "39.28,41.86,42.09,40.81,27.98,36.17,39.74,37.4,39.05"))
                .withQueryParam("longitude", equalTo("-76.62,-87.62,-71.26,-74.07,-82.5,"
                        + "-86.77,-105.02,-121.97,-94.48"))
                .withQueryParam("hourly", equalTo("temperature_2m,wind_speed_10m,"
                        + "wind_gusts_10m,rain,showers,snowfall"))
                .withQueryParam("timeformat", equalTo("unixtime"))
                .withQueryParam("forecast_days", equalTo("3")));
    }

    @Test
    void aLoneGamesAnswerIsReadThoughItIsNoList() {
        clock.set(Instant.parse("2026-09-17T12:00:00Z"));
        feeds.updateIfDue();
        OpenMeteoStubs.forecasts(openMeteo, clock.instant(), List.of(
                new Place().with("wind_speed_10m", 30.0, "2026-09-18T02:00:00Z")));

        assertThat(refresh.refresh()).isEqualTo("1 of 1 outdoor games");

        assertThat(weather("8138", "James Cook", "RB", "BUF"))
                .isEqualTo(Map.of("wind", "19 mph wind"));
    }

    @Test
    void daysBeforeAGameNothingIsAskedAndTheReasonIsGiven() {
        clock.set(TEST_START);
        feeds.updateIfDue();

        assertThat(refresh.refresh()).isEqualTo("no outdoor game in the next day");

        openMeteo.verify(0, anyRequestedFor(anyUrl()));
        assertThat(unknowns("8112", "Garrett Wilson", "WR", "NYJ")).containsEntry("gameWeather",
                "unknown: the forecast is read in the last day before kickoff");
    }

    @Test
    void aFailureKeepsTheLastForecastUntilItIsOldAndTellsOnlyTheOperator() {
        refreshed();
        OpenMeteoStubs.answer(openMeteo, 400,
                "{\"error\":true,\"reason\":\"Daily API request limit exceeded.\"}");
        clock.advance(Duration.ofHours(1));

        assertThat(refresh.refresh()).startsWith("unavailable: ");

        assertOperatorToldOfOutage("open-meteo", "Daily API request limit exceeded");
        assertThat(weather("8112", "Garrett Wilson", "WR", "NYJ")).isNotEmpty();
        clock.advance(Duration.ofHours(5));
        assertThat(clock.instant()).isBefore(Instant.parse("2026-09-21T00:20:00Z"));
        assertThat(unknowns("3678", "Harrison Butker", "K", "KC")).containsEntry("gameWeather",
                "unknown: the forecast hasn't been read in the last few hours");
    }

    @Test
    void theCheckAndTheChatNeverWaitOnTheWeatherService() {
        feeds.updateIfDue();

        ask();

        openMeteo.verify(0, anyRequestedFor(anyUrl()));
        theUserReads("No forecast for Packers at Jets, Vikings at Bears, Eagles at Titans, "
                + "Dolphins at 49ers, Colts at Chiefs: the forecast hasn't been read in "
                + "the last few hours");
    }

    @Test
    void anHourWithNoFigureLeavesTheGameUnknown() {
        places.get(JETS).with("rain", null, "2026-09-20T19:00:00Z");

        assertThat(refreshed()).isEqualTo("8 of 9 outdoor games");

        assertThat(unknowns("8112", "Garrett Wilson", "WR", "NYJ")).containsKey("gameWeather");
    }

    @Test
    void aFigureInAnotherUnitIsRefused() {
        feeds.updateIfDue();
        OpenMeteoStubs.forecasts(openMeteo, clock.instant(), places);
        String body = openMeteo.getStubMappings().getFirst().getResponse().getBody();
        OpenMeteoStubs.answer(openMeteo, 200, body.replace("km/h", "mp/h"));

        assertThat(refresh.refresh()).contains("schema drift", "mp/h");
    }

    @Test
    void anOpenRoofIsReadAndAnUnlistedOneIsUnknown() {
        schedule(csv -> csv
                .replace(",3.5,51.5,closed,", ",3.5,51.5,,")
                .replace(",3,45.5,closed,", ",3,45.5,open,"));
        feeds.updateIfDue();
        List<Place> withHouston = Stream.generate(Place::new).limit(10).toList();
        withHouston.get(2).with("wind_speed_10m", 30.0, "2026-09-20T18:00:00Z");
        OpenMeteoStubs.forecasts(openMeteo, clock.instant(), withHouston);

        assertThat(refresh.refresh()).isEqualTo("10 of 10 outdoor games");

        assertThat(weather("9758", "C.J. Stroud", "QB", "HOU"))
                .isEqualTo(Map.of("wind", "19 mph wind"));
        assertThat(unknowns("6786", "CeeDee Lamb", "WR", "DAL")).containsEntry("gameWeather",
                "unknown: the roof can close and the schedule doesn't say if it will");
    }

    @Test
    void aNeutralGameUnderAHomeTeamsStadiumIsUnknownAndOneAbroadIsRead() {
        schedule(csv -> csv
                .replace("GB,NYJ,Home", "GB,NYJ,Neutral")
                .replace("MIA,SF,Home,,12.5,44.5,outdoors,,", "MIA,SF,Neutral,,12.5,44.5,dome,,")
                .replace("SFO01", "MEL00"));

        feeds.updateIfDue();
        OpenMeteoStubs.forecasts(openMeteo, clock.instant(), places.subList(0, 8));
        assertThat(refresh.refresh()).isEqualTo("8 of 8 outdoor games");

        openMeteo.verify(getRequestedFor(urlPathEqualTo(OpenMeteoStubs.FORECAST_PATH))
                .withQueryParam("latitude", containing("-37.82")));
        assertThat(unknowns("8112", "Garrett Wilson", "WR", "NYJ")).containsEntry("gameWeather",
                "unknown: the schedule doesn't say which stadium it's in");
    }
}
