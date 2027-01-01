package otto.draft;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.harness.WireSeamTest;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

class DraftPositionFeedTest extends WireSeamTest {

    private static final String PATH = "/projections/nfl/2027";
    private static final Instant NOW = Instant.parse("2027-05-10T18:00:00Z");

    @Autowired
    private DraftPositionFeed feed;

    private static void sleeperAnswers() {
        sleeper.stubFor(get(urlPathEqualTo(PATH)).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody("""
                        [{"player_id": "1", "stats": {"adp_dynasty_2qb": 12.5, "adp_ppr": 999}},
                         {"player_id": "2", "stats": {"adp_dynasty_2qb": 999, "pts_ppr": 40}}]
                        """)));
    }

    private Optional<Double> position(String playerId, DraftPositions.League league, Instant at) {
        return feed.read("2027", at).flatMap(positions -> positions.of(playerId, league));
    }

    @Test
    void aPlayerHasAPositionOnlyWherePeopleDraftHim() {
        sleeperAnswers();

        assertThat(position("1", DraftPositions.League.DYNASTY_SUPERFLEX, NOW)).contains(12.5);
        assertThat(position("1", DraftPositions.League.PPR, NOW)).isEmpty();
        assertThat(position("2", DraftPositions.League.DYNASTY_SUPERFLEX, NOW)).isEmpty();
    }

    @Test
    void sleeperIsAskedOnceADay() {
        sleeperAnswers();

        feed.read("2027", NOW);
        feed.read("2027", NOW.plus(Duration.ofHours(23)));
        sleeper.verify(1, getRequestedFor(urlPathEqualTo(PATH)));

        feed.read("2027", NOW.plus(Duration.ofDays(1)));
        sleeper.verify(2, getRequestedFor(urlPathEqualTo(PATH)));
    }

    @Test
    void anOutageKeepsTheLastPositionsForTwoWeeksAndIsRetriedHourly() {
        sleeperAnswers();
        feed.read("2027", NOW);
        sleeper.resetAll();
        sleeper.stubFor(get(urlPathEqualTo(PATH)).willReturn(serverError()));
        Instant twoDaysOn = NOW.plus(Duration.ofDays(2));

        assertThat(position("1", DraftPositions.League.DYNASTY_SUPERFLEX, twoDaysOn))
                .contains(12.5);
        feed.read("2027", twoDaysOn.plus(Duration.ofMinutes(59)));
        sleeper.verify(1, getRequestedFor(urlPathEqualTo(PATH)));

        assertThat(feed.read("2027", NOW.plus(Duration.ofDays(14)))).isEmpty();
        sleeper.verify(2, getRequestedFor(urlPathEqualTo(PATH)));
    }

    @Test
    void aRequestThatFailsLateKeepsWhatAnotherOneJustRead() throws Exception {
        sleeper.stubFor(get(urlPathEqualTo(PATH)).inScenario("two at once")
                .willReturn(serverError().withFixedDelay(1000)).willSetStateTo("one asked"));
        sleeper.stubFor(get(urlPathEqualTo(PATH)).inScenario("two at once")
                .whenScenarioStateIs("one asked").willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                [{"player_id": "1", "stats": {"adp_dynasty_2qb": 12.5}}]
                                """)));
        CompletableFuture<Optional<DraftPositions>> slow =
                CompletableFuture.supplyAsync(() -> feed.read("2027", NOW));
        while (sleeper.getAllServeEvents().isEmpty() && !slow.isDone()) {
            Thread.sleep(10);
        }

        assertThat(position("1", DraftPositions.League.DYNASTY_SUPERFLEX, NOW)).contains(12.5);

        assertThat(slow.get()).isPresent();
        assertThat(position("1", DraftPositions.League.DYNASTY_SUPERFLEX, NOW)).contains(12.5);
    }

    @Test
    void positionsThatNeverArrivedAreEmpty() {
        sleeper.stubFor(get(urlPathEqualTo(PATH)).willReturn(serverError()));

        assertThat(feed.read("2027", NOW)).isEmpty();
    }
}
