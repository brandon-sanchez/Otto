package otto.advice;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class EstimateWordingTest {

    private static final EvidenceBundle BUNDLE = new EvidenceBundle("Write advice.", List.of(
            new EvidenceItem("estimated-routes-1", "test", Optional.empty(), Instant.EPOCH, "test",
                    Map.of("routes", "about 31 a game (estimated)",
                            "targetsPerRoute", "about 0.24 (estimated)")),
            new EvidenceItem("personnel-1", "test", Optional.empty(), Instant.EPOCH, "test",
                    Map.of("twoTightEnds", "12 personnel (one back, two tight ends) on about 16% "
                            + "to 36% of his team's plays (estimated)")),
            new EvidenceItem("news-1", "test", Optional.empty(), Instant.EPOCH, "test",
                    Map.of("report", "He ran 37 routes on Sunday."))),
            List.of(), List.of(), true, Optional.empty(), 600, Optional.empty(), List.of(),
            List.of());

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            He runs 31 routes a game.                | true
            His TPRR is 0.24.                        | true
            He runs an estimated 31 routes a game.   | false
            He ran 37 routes on Sunday.              | false
            He had 31 snaps.                         | false
            They use 12 personnel 16% to 36%.        | true
            Two tight ends play 16% to 36%.          | true
            They use two backs on 16% to 36%.        | true
            Estimates vary. He runs 31 routes.       | true
            His 12 targets led all tight ends.       | false
            He sits when 12 personnel comes on.      | false
            """)
    void onlyAnUnlabelledEstimateFails(String message, boolean fails) {
        assertThat(EstimateWording.failures(BUNDLE, message)).hasSize(fails ? 1 : 0);
    }
}
