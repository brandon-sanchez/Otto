package otto.nflverse;

import java.util.EnumSet;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import otto.aws.DocumentPlacement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The registry is several hand-kept lists. A feed missing from
 * {@link Feeds#ALL} is never refreshed, and two specs sharing an id or a
 * document name overwrite each other's stored file, so both fail here
 * rather than in production.
 */
class FeedRegistryTest {

    @Test
    void everyFeedIdIsRegisteredExactlyOnce() {
        assertThat(Feeds.ALL).extracting(FeedSpec::id).doesNotHaveDuplicates();
        assertThat(EnumSet.copyOf(Feeds.ALL.stream().map(FeedSpec::id).toList()))
                .isEqualTo(EnumSet.allOf(FeedId.class));
    }

    @Test
    void everyFeedIsStoredOutsideTheBundleEveryCheckReads() {
        assertThat(Feeds.ALL).extracting(FeedSpec::documentName)
                .allSatisfy(name -> assertThat(DocumentPlacement.of(name))
                        .isEqualTo(DocumentPlacement.FEED));
    }

    /**
     * Pro Football Reference's data-use terms rule out prompting a model with
     * its content, and any stored figure can end up in a prompt.
     */
    @Test
    void noFeedIsBuiltFromProFootballReference() {
        assertThat(Feeds.ALL).extracting(FeedSpec::tag)
                .doesNotContain("pfr_advstats", "draft_picks", "combine");
        assertThat(Feeds.SNAP_COUNTS.asset("2026")).isEqualTo("snap_counts_new_2026.csv");
    }

    @Test
    void storedDocumentNamesNeverMove() {
        Map<FeedId, String> names = Feeds.ALL.stream()
                .collect(Collectors.toMap(FeedSpec::id, FeedSpec::documentName));

        assertThat(names).containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                Map.entry(FeedId.SCHEDULE, "nflverse-schedule"),
                Map.entry(FeedId.WEEKLY_STATS, "nflverse-weekly-stats"),
                Map.entry(FeedId.SNAP_COUNTS, "nflverse-snap-counts-new"),
                Map.entry(FeedId.WEEKLY_ROSTERS, "nflverse-weekly-rosters"),
                Map.entry(FeedId.DEPTH_CHARTS, "nflverse-depth-charts"),
                Map.entry(FeedId.FTN_CHARTING, "nflverse-ftn-charting"),
                Map.entry(FeedId.PBP_PARTICIPATION, "nflverse-pbp-participation"),
                Map.entry(FeedId.NGS_PASSING, "nflverse-ngs-passing"),
                Map.entry(FeedId.NGS_RECEIVING, "nflverse-ngs-receiving"),
                Map.entry(FeedId.NGS_RUSHING, "nflverse-ngs-rushing"),
                Map.entry(FeedId.PLAY_BY_PLAY, "nflverse-play-by-play"),
                Map.entry(FeedId.EXPECTED_POINTS, "ffopportunity-expected-points"),
                Map.entry(FeedId.EXPECTED_POINTS_LAST_SEASON,
                        "ffopportunity-expected-points-last-season"),
                Map.entry(FeedId.PLAYERS, "nflverse-players"),
                Map.entry(FeedId.TRANSACTIONS, "nflverse-transactions"),
                Map.entry(FeedId.INJURY_REPORTS, "nflverse-injury-reports"),
                Map.entry(FeedId.CONTRACTS, "nflverse-contracts")));
    }
}
