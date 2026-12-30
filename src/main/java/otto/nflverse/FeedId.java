package otto.nflverse;

/**
 * Every release-asset feed Otto reads. The player-id map is an ETag
 * download, not a feed.
 */
public enum FeedId {
    SCHEDULE, WEEKLY_STATS, SNAP_COUNTS, WEEKLY_ROSTERS, DEPTH_CHARTS, FTN_CHARTING,
    PBP_PARTICIPATION, NGS_PASSING, NGS_RECEIVING, NGS_RUSHING, PLAY_BY_PLAY, EXPECTED_POINTS,
    EXPECTED_POINTS_LAST_SEASON, PLAYERS, TRANSACTIONS,
    INJURY_REPORTS
}
