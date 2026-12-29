package otto.advice;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class SignWordingTest {

    private static final EvidenceBundle BUNDLE = new EvidenceBundle("Write advice.", List.of(
            new EvidenceItem("passing-1", "test", Optional.empty(), Instant.EPOCH, "test",
                    Map.of("epaPerDropback", "-0.19 expected points on 427 dropbacks",
                            "epaPerDropbackLastFourWeeks", "0.08 expected points on 90 dropbacks",
                            "completionPercentageOverExpected",
                            "-5.8 percentage points on 380 throws")),
            new EvidenceItem("trade-1", "test", Optional.empty(), Instant.EPOCH, "test",
                    Map.of("net", "-10.6"))),
            List.of(), List.of(), true, Optional.empty(), 600, Optional.empty(), List.of(),
            List.of());

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Jones adds 0.19 expected points a dropback.              | true
            He completes 5.8 points more of his throws than expected. | true
            Jones loses 0.19 expected points a dropback.             | false
            He is at -0.19 expected points a dropback.               | false
            He completes 5.8 points fewer of his throws.             | false
            He added 0.08 a dropback lately.                         | false
            He did it on 427 dropbacks.                              | false
            They come out 10.6 ahead.                                | false
            """)
    void onlyABelowExpectedFigureSaidAsAboveFails(String message, boolean fails) {
        assertThat(SignWording.failures(BUNDLE, message)).hasSize(fails ? 1 : 0);
    }
}
