package otto;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.directory.PlayerDirectoryStore;
import otto.harness.OutboundStubs;
import otto.harness.RecordingOperatorAlerts.Sent;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

class FailSoftScenarioTest extends WireSeamTest {

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private PlayerDirectoryStore directoryStore;

    @Test
    void aBrokenFeedIsTheOperatorsNewsOncePerOutageWhileTheCheckKeepsRunning() {
        SleeperStubs.healthyInSeason(sleeper);
        OutboundStubs.telegramOk(telegram);
        checkRunner.runCheck();
        assertThat(operator.sent()).isEmpty();

        // Sleeper's rosters feed breaks; everything else stays healthy.
        clock.advance(Duration.ofSeconds(61));
        breakRosters();
        checkRunner.runCheck();

        assertThat(operator.sent()).singleElement().satisfies(sent -> {
            assertThat(sent.subject()).isEqualTo("Otto: a data source is down");
            assertThat(sent.body()).contains(SleeperStubs.ROSTERS_PATH, "500");
        });
        telegram.verify(0, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH)));

        // The unaffected Player Directory work kept running on this Check.
        assertThat(directoryStore.read().orElseThrow().checkedAt())
                .isEqualTo(TEST_START.plusSeconds(61));

        // Every later Check that sees the same outage stays quiet.
        clock.advance(Duration.ofSeconds(61));
        checkRunner.runCheck();
        assertThat(operator.sent()).hasSize(1);

        // The feed answers again: one message that it is back.
        clock.advance(Duration.ofSeconds(61));
        sleeper.resetAll();
        SleeperStubs.healthyInSeason(sleeper);
        checkRunner.runCheck();
        clock.advance(Duration.ofSeconds(61));
        checkRunner.runCheck();

        assertThat(operator.sent()).extracting(Sent::subject).containsExactly(
                "Otto: a data source is down", "Otto: a data source is back");
        assertThat(operator.sent().get(1).body()).contains(SleeperStubs.ROSTERS_PATH);

        // A second outage of the same feed is news again.
        clock.advance(Duration.ofSeconds(61));
        breakRosters();
        checkRunner.runCheck();
        assertThat(operator.sent()).extracting(Sent::subject).containsExactly(
                "Otto: a data source is down", "Otto: a data source is back",
                "Otto: a data source is down");
        telegram.verify(0, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH)));
    }

    @Test
    void anOutageTheOperatorCouldNotBeToldIsToldOnTheNextCheck() {
        SleeperStubs.healthyInSeason(sleeper);
        OutboundStubs.telegramOk(telegram);
        checkRunner.runCheck();

        clock.advance(Duration.ofSeconds(61));
        breakRosters();
        operator.failWith(new IllegalStateException("SNS is unreachable"));
        checkRunner.runCheck();
        operator.reset();

        clock.advance(Duration.ofSeconds(61));
        checkRunner.runCheck();

        assertThat(operator.sent()).extracting(Sent::subject)
                .containsExactly("Otto: a data source is down");
    }

    private void breakRosters() {
        sleeper.resetAll();
        SleeperStubs.allNotModified(sleeper);
        sleeper.stubFor(get(urlEqualTo(SleeperStubs.ROSTERS_PATH))
                .willReturn(aResponse().withStatus(500)));
    }
}
