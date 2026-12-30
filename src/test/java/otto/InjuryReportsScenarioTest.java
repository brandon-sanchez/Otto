package otto;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.harness.NflverseStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.InjuryReports;
import otto.nflverse.InjuryReports.GameStatus;
import otto.nflverse.InjuryReports.Listing;
import otto.nflverse.InjuryReports.Practice;
import otto.nflverse.NflverseFeedService;
import otto.nflverse.NflverseStore;

import static org.assertj.core.api.Assertions.assertThat;

class InjuryReportsScenarioTest extends WireSeamTest {

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private NflverseStore store;

    @Test
    void theReportsOfFantasyPositionsAreKeptWithPracticeAndStatus() {
        SleeperStubs.healthyInSeason(sleeper);
        NflverseStubs.healthy(nflverse);

        feeds.updateIfDue();

        assertThat(store.injuryReports().map(InjuryReports::rows).orElseThrow())
                .containsExactlyInAnyOrder(
                        new Listing(16, "00-0036963", "DET", "Ribs", Practice.LIMITED,
                                GameStatus.QUESTIONABLE),
                        new Listing(13, "00-0039337", "NYG", "Heel", Practice.DID_NOT_PRACTICE,
                                GameStatus.QUESTIONABLE),
                        new Listing(13, "00-0041438", "TEN", "Shoulder", Practice.FULL,
                                GameStatus.QUESTIONABLE),
                        new Listing(12, "00-0040719", "JAX", "Ankle", Practice.DID_NOT_PRACTICE,
                                GameStatus.OUT),
                        new Listing(13, "00-0037840", "LAR", "Toe", Practice.LIMITED, null),
                        new Listing(8, "00-0036900", "CIN", null, Practice.FULL, null));
    }
}
