package otto.dynasty;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import otto.directory.DirectoryPlayer;
import otto.directory.PlayerHealth;
import otto.dynasty.KeeperCall.Reason;

import static org.assertj.core.api.Assertions.assertThat;

class KeeperCallTest {

    private static final Instant NOW = Instant.parse("2026-12-31T20:00:00Z");

    private static KeeperChoice.Option option(String name, int value, int cost,
            boolean keepable, boolean inDoubt) {
        PlayerNews news = new PlayerNews(Optional.empty(), Optional.empty(), Optional.empty(),
                inDoubt ? Optional.of(new Report(Optional.empty())) : Optional.empty(),
                Optional.empty(), Optional.empty());
        ContractOutlook outlook = new ContractOutlook(new DirectoryPlayer(name, name, "RB", "TB",
                PlayerHealth.ACTIVE, Optional.empty(), Optional.empty()), Optional.empty(), news,
                Optional.empty(), NflYear.at(NOW), NOW, false);
        return new KeeperChoice.Option(outlook, value, value - cost, keepable, false,
                Optional.empty());
    }

    @Test
    void neitherIsKeptWhenTheLeagueAllowsNeither() {
        KeeperCall call = KeeperCall.between(option("Chase Brown", 9000, 0, false, false),
                option("Bucky Irving", 3000, 0, false, false));

        assertThat(call.reason()).isEqualTo(Reason.NEITHER_ALLOWED);
        assertThat(KeeperWording.answer(call).message())
                .startsWith("<b>You can't keep either one.</b>");
    }

    @Test
    void badNewsDecidesEvenWhenBothCostMoreThanTheyAreWorth() {
        KeeperCall call = KeeperCall.between(option("Bucky Irving", 3600, 8000, true, true),
                option("Chase Brown", 3500, 8000, true, false));

        assertThat(call.reason()).isEqualTo(Reason.NEWS);
        assertThat(call.keep().outlook().name()).isEqualTo("Chase Brown");
    }

    @Test
    void costDecidesBetweenPlayersWorthTheSame() {
        KeeperCall call = KeeperCall.between(option("Bucky Irving", 3600, 200, true, false),
                option("Chase Brown", 3550, 2000, true, false));

        assertThat(KeeperWording.answer(call).message()).isEqualTo("""
                <b>Keep Bucky Irving.</b>

                They're worth about the same in trades, but Brown costs you more to keep.""");
    }
}
