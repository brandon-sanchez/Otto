package otto.alerts;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Test;

import otto.harness.MutableClock;
import otto.harness.RecordingOperatorAlerts;
import otto.harness.RecordingOperatorAlerts.Sent;
import otto.sleeper.SourceResult;
import otto.storage.DocumentBackend;
import otto.storage.JsonStore;

import static org.assertj.core.api.Assertions.assertThat;

class SelfReportServiceTest {

    private final MutableClock clock =
            new MutableClock(Instant.parse("2026-11-01T17:00:00Z"), ZoneOffset.UTC);
    private final RecordingOperatorAlerts operator = new RecordingOperatorAlerts();
    private final SelfReportService reports =
            new SelfReportService(new JsonStore(new MemoryBackend()), operator, clock);

    @Test
    void anOutageNothingAsksAboutAnyMoreClosesAsQuietOnTheNextReport() {
        reports.report("sleeper:/v1/projections/nfl/2026/8", "HTTP 500");

        clock.advance(Duration.ofDays(4));
        reports.report("sleeper:/v1/state/nfl", "HTTP 503");

        assertThat(operator.sent()).extracting(Sent::subject).containsExactly(
                "Otto: a data source is down",
                "Otto: a data source has gone quiet",
                "Otto: a data source is down");
        assertThat(operator.sent().get(1).body()).contains("/2026/8");

        // Closed for good: the week's answer coming back later is no news.
        reports.recovered("sleeper:/v1/projections/nfl/2026/8");
        assertThat(operator.sent()).hasSize(3);
    }

    @Test
    void anOutageThatKeepsFailingStaysOpenPastTheQuietPeriod() {
        reports.report("nflverse player ids", "HTTP 618");
        for (int day = 0; day < 5; day++) {
            clock.advance(Duration.ofDays(1));
            reports.report("nflverse player ids", "HTTP 618");
        }
        reports.report("sleeper:/v1/state/nfl", "HTTP 503");

        assertThat(operator.sent()).extracting(Sent::subject).containsExactly(
                "Otto: a data source is down", "Otto: a data source is down");
    }

    @Test
    void anAnswerFromANamedSourceEndsItsOutageAndAnUnnamedOneDoesNot() {
        reports.reportIfUnavailable(new SourceResult.Unavailable<>("sleeper:/v1/state/nfl", "503"));

        reports.reportIfUnavailable(new SourceResult.Ok<>("cached"));
        assertThat(operator.sent()).hasSize(1);

        reports.reportIfUnavailable(new SourceResult.Ok<>("live", "sleeper:/v1/state/nfl"));
        assertThat(operator.sent()).extracting(Sent::subject).containsExactly(
                "Otto: a data source is down", "Otto: a data source is back");
    }

    @Test
    void aRecoveryTheOperatorCouldNotBeToldIsToldOnTheNextAnswer() {
        reports.report("sleeper:/v1/state/nfl", "503");
        operator.failWith(new IllegalStateException("SNS is unreachable"));
        reports.recovered("sleeper:/v1/state/nfl");
        operator.reset();

        reports.recovered("sleeper:/v1/state/nfl");

        assertThat(operator.sent()).extracting(Sent::subject)
                .containsExactly("Otto: a data source is back");
    }

    private static final class MemoryBackend implements DocumentBackend {

        private final Map<String, byte[]> documents = new ConcurrentHashMap<>();

        @Override
        public Optional<byte[]> load(String name) {
            return Optional.ofNullable(documents.get(name));
        }

        @Override
        public void store(String name, byte[] json) {
            documents.put(name, json);
        }

        @Override
        public void delete(String name) {
            documents.remove(name);
        }
    }
}
