package otto.nflverse;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;

import org.junit.jupiter.api.Test;

import otto.harness.Contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/** What Otto keeps of each deal in nflverse's contract file. */
class ContractsReadTest {

    private static final String PLAYER = "00-0039064";
    private static final FeedSpec.Basis BASIS = new FeedSpec.Basis("2026", false);

    @Test
    void aRookieDealRunsItsFullLength() {
        Contracts.Deal deal = only(Contract.rookie(PLAYER, "RB", 2023, 4));

        assertThat(deal).isEqualTo(new Contracts.Deal(PLAYER, 2023, 4, 0.3, 2026, 2023, false));
        assertThat(deal.rookie()).isTrue();
        assertThat(deal.extension()).isFalse();
    }

    @Test
    void aRookieDealRunsAYearLongerOnceHisTeamTakesTheFifthYear() {
        Contracts.Deal deal = only(Contract.rookie(PLAYER, "WR", 2023, 4).paidThrough(2027));

        assertThat(deal.through()).isEqualTo(2027);
        assertThat(deal.extension()).isFalse();
    }

    @Test
    void anExtensionStartsAfterTheDealHeWasOn() {
        Contracts.Deal deal = only(Contract.signed(PLAYER, "WR", 2026, 4, 54).paidThrough(2031));

        assertThat(deal.through()).isEqualTo(2031);
        assertThat(deal.extension()).isTrue();
    }

    @Test
    void aDealWithANewTeamIsNotAnExtension() {
        Contracts.Deal deal = only(Contract.signed(PLAYER, "RB", 2025, 3, 12));

        assertThat(deal.through()).isEqualTo(2027);
        assertThat(deal.extension()).isFalse();
    }

    @Test
    void voidYearsDontCountAsPlayingYears() {
        assertThat(only(Contract.signed(PLAYER, "RB", 2025, 2, 30).withVoidYears(3)).through())
                .isEqualTo(2026);
    }

    @Test
    void aPlayerTradedSinceHeSignedIsMarked() {
        assertThat(only(Contract.signed(PLAYER, "WR", 2024, 3, 84).traded()).traded()).isTrue();
    }

    @Test
    void aPlayersTeamCanKeepHimUntilHeHasPlayedFourSeasons() {
        assertThat(only(Contract.rookie(PLAYER, "WR", 2024, 3)).teamCanKeepHim()).isTrue();
        assertThat(only(Contract.rookie(PLAYER, "WR", 2023, 4)).teamCanKeepHim()).isFalse();
    }

    @Test
    void dealsThatRanOutAndOtherPositionsAreLeftOut() {
        List<Contracts.Deal> deals = read(Contract.rookie(PLAYER, "RB", 2019, 4).expired(),
                Contract.signed(PLAYER, "RB", 2026, 1, 1),
                Contract.signed("00-0030001", "LT", 2026, 4, 60));

        assertThat(deals).extracting(Contracts.Deal::gsisId, Contracts.Deal::signed)
                .containsExactly(tuple(PLAYER, 2026));
    }

    @Test
    void aPlayerListedTwiceKeepsHisLatestDeal() {
        assertThat(only(Contract.signed(PLAYER, "WR", 2026, 2, 20),
                Contract.signed(PLAYER, "WR", 2024, 4, 9)).signed()).isEqualTo(2026);
    }

    @Test
    void aFileThatIsNotParquetFailsTheDownload() {
        assertThatThrownBy(() -> Feeds.CONTRACTS.rows(
                new ByteArrayInputStream("player,team".getBytes())))
                .isInstanceOf(RuntimeException.class);
    }

    /** Three rows of the file nflverse published on 2026-12-31, written the way it writes them. */
    @Test
    void theFileNflversePublishesIsRead() throws Exception {
        try (InputStream recorded = getClass().getResourceAsStream(
                "/fixtures/nflverse/historical-contracts-recorded.parquet")) {
            assertThat(Feeds.CONTRACTS.read(BASIS, Feeds.CONTRACTS.rows(recorded)))
                    .extracting(Contracts.Deal::gsisId, Contracts.Deal::signed,
                            Contracts.Deal::years, Contracts.Deal::through)
                    .containsExactlyInAnyOrder(tuple("00-0039064", 2026, 4, 2031),
                            tuple("00-0039075", 2023, 4, 2026),
                            tuple("00-0031408", 2026, 3, 2028));
        }
    }

    private static Contracts.Deal only(Contract... deals) {
        List<Contracts.Deal> read = read(deals);
        assertThat(read).hasSize(1);
        return read.getFirst();
    }

    private static List<Contracts.Deal> read(Contract... deals) {
        return Feeds.CONTRACTS.read(BASIS, Feeds.CONTRACTS.rows(
                new ByteArrayInputStream(Contract.parquet(deals))));
    }
}
