package otto;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.harness.NflverseStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.nflverse.NflverseStore;
import otto.nflverse.Transactions;
import otto.nflverse.Transactions.Kind;
import otto.nflverse.Transactions.Move;

import static org.assertj.core.api.Assertions.assertThat;

class TransactionsScenarioTest extends WireSeamTest {

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private NflverseStore store;

    @Test
    void onlyTradesAndInjuredReservePlacementsAreKept() {
        SleeperStubs.healthyInSeason(sleeper);
        NflverseStubs.healthy(nflverse);

        feeds.updateIfDue();

        assertThat(store.transactions().map(Transactions::rows).orElseThrow())
                .contains(
                        new Move("00-0039849", LocalDate.parse("2026-10-12"), Kind.TRADED, "ARI",
                                "HOU"),
                        new Move("00-0034844", LocalDate.parse("2026-12-23"),
                                Kind.INJURED_RESERVE, "PHI", "PHI"))
                .noneMatch(move -> move.gsisId().equals("00-0036265"))
                .noneMatch(move -> move.to().equals("LA"));
    }
}
