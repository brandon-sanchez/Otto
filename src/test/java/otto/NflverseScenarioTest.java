package otto;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.RecordingOperatorAlerts;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.DepthCharts;
import otto.nflverse.FeedId;
import otto.nflverse.NflverseFeedService;
import otto.nflverse.NflverseStore;
import otto.nflverse.PlayerIdMap;
import otto.nflverse.Schedule;
import otto.nflverse.SnapCounts;
import otto.storage.JsonStore;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The nflverse feeds: an hourly timestamp check against the release
 * index, and a download only when a timestamp moves. The release assets
 * are tens of megabytes, so the timestamp is the whole point - the
 * hourly run must cost one small JSON read on an unchanged week.
 */
@ExtendWith(OutputCaptureExtension.class)
class NflverseScenarioTest extends WireSeamTest {

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private NflverseStore store;

    @Autowired
    private JsonStore documents;

    private void healthyFeeds() {
        SleeperStubs.healthyInSeason(sleeper);
        NflverseStubs.healthy(nflverse);
        OutboundStubs.telegramOk(telegram);
    }

    @Test
    void theFirstRunDownloadsEverySourceAndStoresIt() {
        healthyFeeds();

        feeds.updateIfDue();

        nflverse.verify(1, getRequestedFor(urlEqualTo(NflverseStubs.STATS_2026_PATH)));
        nflverse.verify(1, getRequestedFor(urlEqualTo(NflverseStubs.DEPTH_2026_PATH)));
        nflverse.verify(1, getRequestedFor(urlEqualTo(NflverseStubs.PLAYER_IDS_PATH)));
        nflverse.verify(1, getRequestedFor(urlEqualTo(NflverseStubs.SNAPS_2026_PATH)));
        nflverse.verify(1, getRequestedFor(urlEqualTo(NflverseStubs.SCHEDULE_PATH)));
        nflverse.verify(1, getRequestedFor(urlEqualTo(NflverseStubs.FTN_2026_PATH)));
        nflverse.verify(1, getRequestedFor(urlEqualTo(NflverseStubs.PFR_DEFENSE_2026_PATH)));
        nflverse.verify(1, getRequestedFor(urlEqualTo(NflverseStubs.PFR_PASSING_2026_PATH)));

        // The schedule file carries every season since 1999; only the
        // regular season of this season and the last one is kept.
        Schedule schedule = store.schedule().orElseThrow();
        assertThat(schedule.rows()).hasSize(21)
                .allMatch(game -> game.season().equals("2026") || game.season().equals("2025"))
                .noneMatch(game -> game.gameId().equals("2025_19_GB_CHI"));
        assertThat(schedule.rows()).filteredOn(game -> game.gameId().equals("2026_01_SF_LA"))
                .singleElement()
                .isEqualTo(new Schedule.Game("2026_01_SF_LA", "2026", 1,
                        Instant.parse("2026-09-11T00:35:00Z"), "LAR", "SF", true,
                        "00-0026498", "00-0037834", "Sean McVay", "Kyle Shanahan",
                        new Schedule.Line(3.5, 47.5), new Schedule.Venue("MEL00", "dome", true)));
        assertThat(schedule.rows()).filteredOn(game -> game.gameId().equals("2026_04_NE_BUF"))
                .singleElement()
                .extracting(Schedule.Game::finished).isEqualTo(false);

        // Only the four positions the Player Directory keeps survive the
        // trim, and only regular-season rows: the kicker and the playoff
        // row in the fixture are dropped.
        assertThat(store.weeklyStats().orElseThrow().rows())
                .allMatch(row -> !row.position().equals("K"))
                .hasSize(19);
        assertThat(store.depthCharts().orElseThrow().rows())
                .extracting(spot -> spot.team() + " " + spot.label())
                .containsExactlyInAnyOrder("GB RB1", "GB QB1", "GB TE1", "BUF RB1", "BUF RB2",
                        "BUF TE1", "BUF LDT1", "LAR WR1");
        PlayerIdMap ids = store.playerIds().orElseThrow();
        assertThat(ids.gsisFor("5850")).contains("00-0035700");
        assertThat(ids.gsisFor("8138")).contains("00-0037248");
        assertThat(ids.gsisFor("NA")).isEmpty();
        assertThat(ids.pfrFor("4034")).contains("McCaCh01");
        assertThat(store.snapCounts().orElseThrow().rows())
                .extracting(row -> row.pfrId() + "=" + row.offensePct())
                .contains("NacuPu00=0.78", "WillKy02=0.65", "AkerCa00=0.35");
    }

    @Test
    void aFinishedSeasonsSnapCountsAreRelabelledEvenThoughTheFileNeverMoves() {
        healthyFeeds();
        feeds.updateIfDue();
        assertThat(store.snapCounts().orElseThrow().priorSeasonFinal()).isFalse();
        nflverse.resetRequests();

        // Week 1 of the next season reads the same, long-final 2026 file.
        // RoleShares drops last season's shares by this flag, so it has to
        // follow the calendar even though nothing is downloaded.
        SleeperStubs.stubJson(sleeper, SleeperStubs.STATE_PATH,
                "sleeper/state-nfl-2027-week1.json", "state-v2");
        clock.advance(Duration.ofHours(2));
        feeds.updateIfDue();

        nflverse.verify(0, getRequestedFor(urlEqualTo(NflverseStubs.SNAPS_2026_PATH)));
        assertThat(store.snapCounts().orElseThrow().season()).isEqualTo("2026");
        assertThat(store.snapCounts().orElseThrow().priorSeasonFinal()).isTrue();
    }

    @Test
    void aRunInsideTheHourNeverTouchesTheWire() {
        healthyFeeds();
        feeds.updateIfDue();
        nflverse.resetRequests();

        clock.advance(Duration.ofMinutes(59));
        feeds.updateIfDue();

        nflverse.verify(0, getRequestedFor(urlEqualTo(NflverseStubs.STATS_RELEASE_PATH)));
        nflverse.verify(0, getRequestedFor(urlEqualTo(NflverseStubs.STATS_2026_PATH)));
    }

    @Test
    void aScheduledRunThatFiresAFewMillisecondsEarlyIsStillDue() {
        healthyFeeds();
        feeds.updateIfDue();
        nflverse.resetRequests();

        clock.advance(Duration.ofHours(1).minusMillis(3));
        feeds.updateIfDue();

        nflverse.verify(1, getRequestedFor(urlEqualTo(NflverseStubs.STATS_RELEASE_PATH)));
    }

    @Test
    void eachRunLogsWhichFeedsChangedAndWhichWeeksBecameComplete(CapturedOutput output) {
        SleeperStubs.waiverWeek(sleeper);
        NflverseStubs.waiverWeekMissingAGame(nflverse);
        OutboundStubs.telegramOk(telegram);
        clock.set(Instant.parse("2026-09-15T20:00:00Z"));
        feeds.updateIfDue();

        NflverseStubs.lateSnapCountsArrive(nflverse);
        clock.advance(Duration.ofHours(1));
        NflverseFeedService.Result result = feeds.updateIfDue();

        assertThat(result.feed(FeedId.SNAP_COUNTS))
                .isInstanceOfSatisfying(NflverseFeedService.Update.Downloaded.class,
                        downloaded -> assertThat(downloaded.weeksCompleted()).containsExactly(1));
        assertThat(result.feed(FeedId.WEEKLY_STATS))
                .isInstanceOf(NflverseFeedService.Update.Unchanged.class);
        assertThat(output.getOut())
                .contains("INFO")
                .contains("nflverse run: ")
                .contains("snap counts downloaded")
                .contains("week 1 now complete")
                .contains("weekly stats unchanged");
    }

    @Test
    void anHourlyCheckReadsTheTimestampAndDownloadsOnlyOnChange() {
        healthyFeeds();
        feeds.updateIfDue();
        nflverse.resetRequests();

        // An hour later the release index still reports the same asset
        // timestamp: the check happens, the multi-megabyte body does not.
        clock.advance(Duration.ofHours(1));
        feeds.updateIfDue();

        nflverse.verify(1, getRequestedFor(urlEqualTo(NflverseStubs.STATS_RELEASE_PATH)));
        nflverse.verify(0, getRequestedFor(urlEqualTo(NflverseStubs.STATS_2026_PATH)));

        // The asset is republished; now the download is worth its bytes.
        NflverseStubs.weeklyStatsRepublished(nflverse);
        clock.advance(Duration.ofHours(1));
        feeds.updateIfDue();

        nflverse.verify(1, getRequestedFor(urlEqualTo(NflverseStubs.STATS_2026_PATH)));
    }

    @Test
    void aReleaseAssetIsReadThroughTheRedirectGitHubAnswersWith() {
        healthyFeeds();
        // Every GitHub release-asset URL answers 302 to the object store
        // that holds the bytes. A client that refused redirects would
        // never read a single nflverse file in production.
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_2026_PATH))
                .willReturn(aResponse().withStatus(302)
                        .withHeader("Location", "/object-store/stats_player_week_2026.csv")));
        NflverseStubs.stubCsv(nflverse, "/object-store/stats_player_week_2026.csv",
                "nflverse/stats-player-week-2026.csv");

        feeds.updateIfDue();

        assertThat(store.weeklyStats().orElseThrow().rows()).hasSize(19);
    }

    @Test
    void aRenamedColumnFailsLoudlyInsteadOfPricingTheWeekAtZero() {
        healthyFeeds();
        NflverseStubs.stubCsv(nflverse, NflverseStubs.STATS_2026_PATH,
                "nflverse/stats-player-week-2026-drifted.csv");

        feeds.updateIfDue();

        // A name-keyed read survives added and reordered columns, but a
        // renamed one would read as blank and count as zero. Nothing is
        // stored, and the operator hears about the blind spot.
        assertThat(store.weeklyStats()).isEmpty();
        assertOperatorToldOfOutage("stats_player", "schema drift");
    }

    @Test
    void aDepthChartDateThisCodeCannotReadFailsInsteadOfSortingAsText() {
        healthyFeeds();
        // Day-first dates sort as text into an order the calendar does
        // not agree with, which would hand the newest chart's rank to
        // the wrong snapshot - and the rank a player held on the chart
        // before this one is what a promotion is read from.
        NflverseStubs.stubCsv(nflverse, NflverseStubs.DEPTH_2026_PATH,
                "nflverse/depth-charts-2026-drifted-date.csv");

        feeds.updateIfDue();

        assertThat(store.depthCharts()).isEmpty();
        assertOperatorToldOfOutage("depth_charts", "schema drift");

        // The feeds that still parse are unaffected.
        assertThat(store.weeklyStats()).isPresent();
        assertThat(store.playerIds()).isPresent();
    }

    @Test
    void aChartPublishedWithAnOffsetOrdersAgainstOneWrittenWithAZ() {
        healthyFeeds();
        NflverseStubs.stubCsv(nflverse, NflverseStubs.DEPTH_2026_PATH,
                "nflverse/depth-charts-2026-mixed-formats.csv");

        feeds.updateIfDue();

        // The three rows name the same three moments whichever way they
        // are written, so the newest chart is still the newest one and
        // Jacobs still reads as promoted from RB2.
        DepthCharts.Spot jacobs = store.depthCharts().orElseThrow().rows().stream()
                .filter(spot -> spot.gsisId().equals("00-0035700"))
                .findFirst().orElseThrow();
        assertThat(jacobs.rank()).isEqualTo(1);
        assertThat(jacobs.previousRank()).isEqualTo(2);
        assertThat(jacobs.promoted()).isTrue();
    }

    @Test
    void aDownedNflverseSourceIsReportedOnceAndLeavesTheOthersRunning() {
        healthyFeeds();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_RELEASE_PATH))
                .willReturn(aResponse().withStatus(503)));

        feeds.updateIfDue();

        assertOperatorToldOfOutage("nflverse weekly stats", "stats_player");
        telegram.verify(0, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH)));

        // The unaffected feeds still landed on this run.
        assertThat(store.depthCharts()).isPresent();
        assertThat(store.playerIds()).isPresent();

        // The same outage is reported once; the feed's return ends it.
        clock.advance(Duration.ofHours(1));
        feeds.updateIfDue();
        assertThat(operator.sent()).hasSize(1);

        NflverseStubs.healthy(nflverse);
        clock.advance(Duration.ofHours(1));
        feeds.updateIfDue();
        assertThat(operator.sent()).extracting(RecordingOperatorAlerts.Sent::subject)
                .containsExactly("Otto: a data source is down", "Otto: a data source is back");
        assertThat(operator.sent().get(1).body()).startsWith("nflverse weekly stats ");
    }

    @Test
    void aDownedSnapFeedDoesNotFailTheBoardFeeds() {
        healthyFeeds();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.SNAPS_RELEASE_PATH))
                .willReturn(aResponse().withStatus(503)));

        NflverseFeedService.Result result = feeds.updateIfDue();

        assertThat(result.feed(FeedId.SNAP_COUNTS)).isInstanceOf(NflverseFeedService.Update.Unavailable.class);
        assertThat(store.snapCounts()).isEmpty();
        assertThat(store.weeklyStats()).isPresent();
        assertThat(store.depthCharts()).isPresent();
        assertThat(store.playerIds()).isPresent();
    }

    @Test
    void snapCountsComeFromTheNewFileThoughTheOldOneSitsBesideIt() {
        healthyFeeds();

        feeds.updateIfDue();

        nflverse.verify(1, getRequestedFor(urlEqualTo(NflverseStubs.SNAPS_2026_PATH)));
        nflverse.verify(0, getRequestedFor(urlEqualTo(NflverseStubs.PFR_SNAPS_2026_PATH)));
        assertThat(store.snapCounts().orElseThrow().rows())
                .extracting(row -> row.pfrId() + " " + row.offenseSnaps() + " " + row.offensePct())
                .containsExactlyInAnyOrder("MahoPa00 62 1.0", "JeffJu00 48 0.78",
                        "NacuPu00 60 0.78", "WillKy02 50 0.65", "AkerCa00 27 0.35");
    }

    @Test
    void anUnpublishedSnapFileReachesTheOperatorAndIsNotReplacedByTheOldOne() {
        healthyFeeds();
        NflverseStubs.newSnapCountsUnpublished(nflverse);
        Instant yesterday = clock.instant().minus(Duration.ofDays(1));
        documents.write("nflverse-snap-counts", new SnapCounts("2026", false, yesterday,
                yesterday, null, List.of(new SnapCounts.SnapLine("NacuPu00", "WR", "LAR",
                        1, 60, 0.78, "2026_01_SF_LA"))));

        feeds.updateIfDue();

        assertOperatorToldOfOutage("nflverse snap counts", "snap_counts_new_2026.csv");
        nflverse.verify(0, getRequestedFor(urlEqualTo(NflverseStubs.PFR_SNAPS_2026_PATH)));
        assertThat(store.snapCounts()).isEmpty();
    }

    @Test
    void aSnapFileWithoutItsShareColumnReachesTheOperatorAndIsNotStored() {
        healthyFeeds();
        NflverseStubs.stubCsv(nflverse, NflverseStubs.SNAPS_2026_PATH,
                "nflverse/snap-counts-2026-drifted.csv");

        feeds.updateIfDue();

        assertOperatorToldOfOutage("nflverse snap counts", "schema drift", "offense_pct");
        assertThat(store.snapCounts()).isEmpty();
    }
}
