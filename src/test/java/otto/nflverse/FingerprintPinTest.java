package otto.nflverse;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Each spec's fingerprint over one fixed row, pinned. A fingerprint moves
 * only when the content a spec measures changes shape, and then every
 * stored unit would read as corrected unless the spec's
 * {@code contentVersion} is bumped with it. The pin turns that
 * remember-to-bump convention into a failing build.
 */
class FingerprintPinTest {

    private static final Instant KICKOFF = Instant.parse("2026-09-11T00:35:00Z");
    private static final Instant CHARTED_AT = Instant.parse("2026-09-30T07:30:00Z");
    private static final Instant PULLED_AT = Instant.parse("2026-09-28T17:01:50.896745Z");

    @Test
    void scheduleContent() {
        pin(Feeds.SCHEDULE, 3, 6398640526969526180L,
                new Schedule.Game("2026_01_SF_LA", "2026", 1, KICKOFF, "LAR", "SF", true,
                        null, null, null, null, new Schedule.Line(3.5, 47.5),
                        Schedule.Venue.UNLISTED));
    }

    @Test
    void weeklyStatsContent() {
        pin(Feeds.WEEKLY_STATS, 3, -8389613619742044895L,
                new WeeklyStats.StatLine("00-0041021", "Running Back SF", "RB", "SF", "LAR", 1,
                        new WeeklyStats.Usage(31, 26, 0.22, 0.5, 0.04, 0.36, 1.2, null),
                        Map.of("rush_att", 13.0, "rush_yd", 53.0)));
    }

    @Test
    void snapCountsContent() {
        pin(Feeds.SNAP_COUNTS, 3, 6830604234731868491L,
                new SnapCounts.SnapLine("RbSF00", "RB", "SF", 1, 41, 0.62, "2026_01_SF_LA"));
    }

    @Test
    void weeklyRostersContent() {
        pin(Feeds.WEEKLY_ROSTERS, 1, -745542852120132812L,
                new WeeklyRosters.Standing("00-0041021", 1, "A01", "SF"));
    }

    @Test
    void depthChartsContent() {
        pin(Feeds.DEPTH_CHARTS, 2, -3758123469200249864L,
                new DepthCharts.Spot("00-0041021", "Running Back SF", "SF", "RB", 1, 2,
                        CHARTED_AT, null));
    }

    @Test
    void defensiveDepthChartsContent() {
        pin(Feeds.DEPTH_CHARTS, 2, 8551938250441289245L,
                new DepthCharts.Spot("00-0041022", "Corner SF", "SF", "LCB", 2, 1,
                        CHARTED_AT, DefensiveGroup.CORNERBACK));
    }

    @Test
    void ftnChartingContent() {
        pin(Feeds.FTN_CHARTING, 5, 82883256071658416L,
                new FtnCharting.Play("2026_01_SF_LA", 1, PULLED_AT, "1", 1,
                        new FtnCharting.Snap("40", FtnCharting.Formation.SHOTGUN, 6, true, true,
                                false, false, false, 5, false),
                        new FtnCharting.Ball(true, false, true)));
    }

    @Test
    void playByPlayContent() {
        pin(Feeds.PLAY_BY_PLAY, 8, 6227130785135473948L,
                new PlayByPlay.Opportunity("2026_01_SF_LA", "40", 1, "SF", "LAR",
                        PlayByPlay.Kind.TARGET, "00-0041021", 14, 9, 3, 95, 12, null, 1.4,
                        2, 0.442, true, true));
    }

    @Test
    void playByPlayCarryContent() {
        pin(Feeds.PLAY_BY_PLAY, 8, 3829665941305453774L,
                new PlayByPlay.Opportunity("2026_01_SF_LA", "62", 1, "SF", "LAR",
                        PlayByPlay.Kind.CARRY, "00-0041021", 14, null, 3, 95, -2,
                        PlayByPlay.RunSide.LEFT, null, 2, 0.442, null, null));
    }

    @Test
    void playByPlayDropbackContent() {
        pin(Feeds.PLAY_BY_PLAY, 8, -4952900429582785418L,
                new PlayByPlay.Dropback("2026_01_SF_LA", "40", 1, "SF", "LAR", "00-0036389",
                        false, 0.41, 12.5, true, true));
    }

    @Test
    void playByPlayNeutralPlaysContent() {
        pin(Feeds.PLAY_BY_PLAY, 8, -1888729765994194612L,
                new PlayByPlay.NeutralPlays("2026_01_SF_LA", 1, "SF", 48, 27, 25.5));
    }

    @Test
    void playByPlayExtraContent() {
        pin(Feeds.PLAY_BY_PLAY, 8, -6568096000973808355L,
                new PlayByPlay.Extra("2026_01_SF_LA", "40", 1, "SF",
                        PlayByPlay.ExtraKind.LATERAL_CATCH, "00-0036389", 12, true, 4, 95, 0.442));
    }

    @Test
    void playByPlayWipedTouchdownContent() {
        pin(Feeds.PLAY_BY_PLAY, 8, 62857223749787893L,
                new PlayByPlay.WipedTouchdown("2026_01_SF_LA", "40", 1, "SF",
                        PlayByPlay.Kind.TARGET, "00-0036389", "00-0041021", 43, 29, true, false, true));
    }

    @Test
    void expectedPointsContent() {
        pin(Feeds.EXPECTED_POINTS, 2, 3435587484668712326L,
                new ExpectedPoints.Line("00-0041021", "RB", "SF", 1, "2026_01_SF_LA", 1.0, 0.78,
                        17.3, 11.05, 2.0, 31.0, 13.0, 26.0));
    }

    @Test
    void playersContent() {
        pin(Feeds.PLAYERS, 1, 4702601717725977452L,
                new Players.Player("00-0041021", "BackRu00", "Running Back SF", "RB",
                        LocalDate.parse("2003-03-16"), new Players.Draft(2025, 1, 22, "SF")));
    }

    @Test
    void transactionsContent() {
        pin(Feeds.TRANSACTIONS, 2, 2942952609708669839L,
                new Transactions.Move("00-0039849", LocalDate.parse("2026-10-12"),
                        Transactions.Kind.TRADED, "ARI", "HOU"));
    }

    @Test
    void injuryReportsContent() {
        pin(Feeds.INJURY_REPORTS, 1, -6126686045395786523L,
                new InjuryReports.Listing(16, "00-0036963", "DET", "Ribs",
                        InjuryReports.Practice.LIMITED, InjuryReports.GameStatus.QUESTIONABLE));
    }

    @Test
    void contractsContent() {
        pin(Feeds.CONTRACTS, 1, -2177775567825684849L,
                new Contracts.Deal("00-0039064", 2026, 4, 54.0, 2031, 2023, false));
    }

    @Test
    void pbpParticipationContent() {
        pin(Feeds.PBP_PARTICIPATION, 1, 5781561941494782773L,
                new PbpParticipation.TeamGame("2025_01_KC_LAC", 1, "KC", "LAC", 8, 3, 5,
                        Map.of("COVER_3", 3, "COVER_1", 2), 2, Map.of("00-0030506", 6)));
    }

    @Test
    void nextGenStatsContent() {
        NextGenStats.Line line = new NextGenStats.Line("2026", 1, "00-0036264", "Jordan Love",
                "QB", "GB", Map.of(NextGenColumn.AVG_TIME_TO_THROW, 2.62,
                        NextGenColumn.AGGRESSIVENESS, 12.1));
        pin(Feeds.NGS_PASSING, 2, 7692232138300070L, line);
        pin(Feeds.NGS_RECEIVING, 2, 7692232138300070L, line);
        pin(Feeds.NGS_RUSHING, 2, 7692232138300070L, line);
    }

    private static <R> void pin(FeedSpec<R, ?> spec, int contentVersion, long fingerprint,
            R row) {
        assertThat(spec.contentVersion())
                .as("%s contentVersion: bump it with the pinned fingerprint", spec.id())
                .isEqualTo(contentVersion);
        assertThat(Coverage.fingerprint(Coverage.sha256(), spec.content(row)))
                .as("%s content changed shape: bump %s.contentVersion() past %d so stored"
                        + " fingerprints are replaced instead of read as corrections, then re-pin"
                        + " both values here", spec.id(), spec.getClass().getSimpleName(),
                        spec.contentVersion())
                .isEqualTo(fingerprint);
    }
}
