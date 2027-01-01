package otto.harness;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.util.zip.GZIPOutputStream;

import com.github.tomakehurst.wiremock.WireMockServer;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

/**
 * Recorded-fixture stubs for the three feeds behind player analysis: the
 * nflverse release index (the timestamp check), the release assets
 * themselves, and the DynastyProcess player-id mapping.
 *
 * The fixtures keep the real column sets and the real JSON keys, trimmed
 * to the rows the scenarios need.
 */
public final class NflverseStubs {

    public static final String STATS_RELEASE_PATH =
            "/repos/nflverse/nflverse-data/releases/tags/stats_player";
    public static final String DEPTH_RELEASE_PATH =
            "/repos/nflverse/nflverse-data/releases/tags/depth_charts";
    public static final String ROSTERS_RELEASE_PATH =
            "/repos/nflverse/nflverse-data/releases/tags/weekly_rosters";
    public static final String SNAPS_RELEASE_PATH =
            "/repos/nflverse/nflverse-data/releases/tags/snap_counts";
    public static final String SCHEDULE_RELEASE_PATH =
            "/repos/nflverse/nflverse-data/releases/tags/schedules";
    public static final String FTN_RELEASE_PATH =
            "/repos/nflverse/nflverse-data/releases/tags/ftn_charting";
    public static final String PARTICIPATION_RELEASE_PATH =
            "/repos/nflverse/nflverse-data/releases/tags/pbp_participation";
    public static final String NGS_RELEASE_PATH =
            "/repos/nflverse/nflverse-data/releases/tags/nextgen_stats";
    public static final String PBP_RELEASE_PATH =
            "/repos/nflverse/nflverse-data/releases/tags/pbp";
    public static final String PLAYERS_RELEASE_PATH =
            "/repos/nflverse/nflverse-data/releases/tags/players";
    public static final String TRANSACTIONS_RELEASE_PATH =
            "/repos/nflverse/nflverse-data/releases/tags/transactions";
    private static final String CONTRACTS_RELEASE_PATH =
            "/repos/nflverse/nflverse-data/releases/tags/contracts";
    public static final String INJURIES_RELEASE_PATH =
            "/repos/nflverse/nflverse-data/releases/tags/injuries";
    public static final String EXPECTED_POINTS_RELEASE_PATH =
            "/repos/ffverse/ffopportunity/releases/tags/latest-data";

    private static final String DOWNLOAD = "/nflverse/nflverse-data/releases/download/";
    public static final String STATS_2026_PATH = DOWNLOAD + "stats_player/stats_player_week_2026.csv";
    public static final String STATS_2025_PATH = DOWNLOAD + "stats_player/stats_player_week_2025.csv";
    public static final String DEPTH_2026_PATH = DOWNLOAD + "depth_charts/depth_charts_2026.csv";
    public static final String ROSTERS_2026_PATH =
            DOWNLOAD + "weekly_rosters/roster_weekly_2026.csv";
    public static final String SNAPS_2026_PATH =
            DOWNLOAD + "snap_counts/snap_counts_new_2026.csv";
    public static final String PFR_SNAPS_2026_PATH =
            DOWNLOAD + "snap_counts/snap_counts_2026.csv";
    public static final String SNAPS_2025_PATH =
            DOWNLOAD + "snap_counts/snap_counts_new_2025.csv";
    public static final String SCHEDULE_PATH = DOWNLOAD + "schedules/games.csv";
    public static final String FTN_2026_PATH = DOWNLOAD + "ftn_charting/ftn_charting_2026.csv";
    public static final String PARTICIPATION_2025_PATH =
            DOWNLOAD + "pbp_participation/pbp_participation_2025.csv";
    public static final String NGS_PASSING_PATH = DOWNLOAD + "nextgen_stats/ngs_passing.csv.gz";
    public static final String NGS_RECEIVING_PATH = DOWNLOAD + "nextgen_stats/ngs_receiving.csv.gz";
    public static final String NGS_RUSHING_PATH = DOWNLOAD + "nextgen_stats/ngs_rushing.csv.gz";
    public static final String PBP_2026_PATH = DOWNLOAD + "pbp/play_by_play_2026.csv";
    public static final String PBP_2025_PATH = DOWNLOAD + "pbp/play_by_play_2025.csv";
    public static final String PLAYERS_PATH = DOWNLOAD + "players/players.csv";
    public static final String TRANSACTIONS_2026_PATH =
            DOWNLOAD + "transactions/transactions_2026.csv";
    public static final String CONTRACTS_PATH =
            DOWNLOAD + "contracts/historical_contracts.parquet";
    public static final String INJURIES_2026_PATH = DOWNLOAD + "injuries/injuries_2026.csv";
    public static final String EXPECTED_POINTS_2026_PATH =
            "/ffverse/ffopportunity/releases/download/latest-data/ep_weekly_2026.csv";
    public static final String EXPECTED_POINTS_2025_PATH =
            "/ffverse/ffopportunity/releases/download/latest-data/ep_weekly_2025.csv";

    public static final String PLAYER_IDS_PATH = "/dynastyprocess/data/master/files/db_playerids.csv";

    private NflverseStubs() {
    }

    /** Every nflverse feed healthy, at the timestamps the release index reports. */
    public static void healthy(WireMockServer nflverse) {
        schedule(nflverse);
        ftnCharting(nflverse);
        participation(nflverse);
        nextGenStats(nflverse);
        usageSources(nflverse);
        stubJson(nflverse, STATS_RELEASE_PATH, "nflverse/release-stats-player.json");
        stubJson(nflverse, DEPTH_RELEASE_PATH, "nflverse/release-depth-charts.json");
        stubJson(nflverse, ROSTERS_RELEASE_PATH, "nflverse/release-weekly-rosters.json");
        stubJson(nflverse, SNAPS_RELEASE_PATH, "nflverse/release-snap-counts.json");
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-2026.csv");
        stubCsv(nflverse, STATS_2025_PATH, "nflverse/stats-player-week-2025.csv");
        stubCsv(nflverse, DEPTH_2026_PATH, "nflverse/depth-charts-2026.csv");
        stubCsv(nflverse, ROSTERS_2026_PATH, "nflverse/roster-weekly-2026.csv");
        stubCsv(nflverse, SNAPS_2026_PATH, "nflverse/snap-counts-2026.csv");
        stubCsv(nflverse, SNAPS_2025_PATH, "nflverse/snap-counts-2026.csv");
        stubCsv(nflverse, PLAYER_IDS_PATH, "nflverse/db-playerids.csv");
    }

    /**
     * The nflverse side of a waiver week: a depth chart that shows one
     * promotion since the chart before it, stat lines that rank four
     * defences, and the id mapping the join needs.
     */
    public static void waiverWeek(WireMockServer nflverse) {
        schedule(nflverse);
        ftnCharting(nflverse);
        participation(nflverse);
        nextGenStats(nflverse);
        usageSources(nflverse);
        stubJson(nflverse, STATS_RELEASE_PATH, "nflverse/release-stats-player.json");
        stubJson(nflverse, DEPTH_RELEASE_PATH, "nflverse/release-depth-charts.json");
        stubJson(nflverse, ROSTERS_RELEASE_PATH, "nflverse/release-weekly-rosters.json");
        stubJson(nflverse, SNAPS_RELEASE_PATH, "nflverse/release-snap-counts.json");
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-waivers.csv");
        stubCsv(nflverse, DEPTH_2026_PATH, "nflverse/depth-charts-waivers.csv");
        stubCsv(nflverse, ROSTERS_2026_PATH, "nflverse/roster-weekly-waivers.csv");
        stubCsv(nflverse, SNAPS_2026_PATH, "nflverse/snap-counts-waivers.csv");
        stubCsv(nflverse, PLAYER_IDS_PATH, "nflverse/db-playerids-waivers.csv");
    }

    /**
     * The waiver week with a player register that holds the free agents
     * the snap counts list, so their snaps join their usage.
     */
    public static void waiverWeekWithThePlayerRegister(WireMockServer nflverse) {
        waiverWeek(nflverse);
        stubCsv(nflverse, PLAYERS_PATH, "nflverse/players-waivers.csv");
    }

    /**
     * The waiver week with the player register, under a schedule whose
     * only final week is week 1's three games, and with week 1 held in
     * full by the weekly stats and the snap counts: the waiver board's
     * latest completed week has arrived.
     */
    public static void waiverWeekReadyForTheBoard(WireMockServer nflverse) {
        waiverWeekWithThePlayerRegister(nflverse);
        stubCsv(nflverse, SCHEDULE_PATH, "nflverse/games-waivers.csv");
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-waivers-every-team.csv");
    }

    /**
     * Republishes the board-ready week's stats with a stat correction:
     * Wandale Robinson's 13 targets become 11, a 19% target share.
     */
    public static void waiverWeekStatsCorrected(WireMockServer nflverse) {
        weeklyStatsRepublished(nflverse);
        stubCsv(nflverse, STATS_2026_PATH,
                "nflverse/stats-player-week-waivers-every-team-corrected.csv");
    }

    /**
     * The board-ready waiver week, except that the snap counts have not
     * yet published week 1's Buffalo at Miami game.
     */
    public static void waiverWeekMissingAGame(WireMockServer nflverse) {
        waiverWeekReadyForTheBoard(nflverse);
        stubCsv(nflverse, SNAPS_2026_PATH, "nflverse/snap-counts-waivers-short.csv");
    }

    /**
     * The waiver week missing a game, whose weekly stats also lack week
     * 1 for Dallas, Atlanta and Miami.
     */
    public static void waiverWeekMissingAGameAndThreeTeamsStats(WireMockServer nflverse) {
        waiverWeekMissingAGame(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-waivers.csv");
    }

    /**
     * The board-ready waiver week under a schedule that has not yet
     * recorded week 1's results, though Sleeper has moved on to week 2.
     */
    public static void waiverWeekWithAnUnscoredSchedule(WireMockServer nflverse) {
        waiverWeekReadyForTheBoard(nflverse);
        stubCsv(nflverse, SCHEDULE_PATH, "nflverse/games-waivers-unscored.csv");
    }

    /** Republishes the snap counts with week 1's Buffalo at Miami game in them. */
    public static void lateSnapCountsArrive(WireMockServer nflverse) {
        stubJson(nflverse, SNAPS_RELEASE_PATH, "nflverse/release-snap-counts-late.json");
        stubCsv(nflverse, SNAPS_2026_PATH, "nflverse/snap-counts-waivers.csv");
    }

    /**
     * The same waiver week with three played weeks on record, over
     * which one back's share of his own backfield climbs 54%, 58%, 62%.
     * That is the slow lane and the rising trend in one file.
     */
    public static void waiverWeekWithAGrowingRole(WireMockServer nflverse) {
        waiverWeek(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-usage-breakout.csv");
        stubCsv(nflverse, SNAPS_2026_PATH, "nflverse/snap-counts-growing-role.csv");
    }

    /**
     * A week in which two free agents took the offence themselves, with
     * no injury behind either: a receiver on 39% of his team's targets
     * and a back on 91% of his backfield's work, both in one game.
     */
    public static void waiverWeekWithEarnedRoles(WireMockServer nflverse) {
        waiverWeek(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-earned-roles.csv");
        stubCsv(nflverse, SNAPS_2026_PATH, "nflverse/snap-counts-earned-roles.csv");
    }

    /**
     * The same waiver week, except that the man ahead on the chart is
     * designated to return from injured reserve rather than gone for
     * the season. His role is a loan, so it is not a breakout.
     */
    public static void waiverWeekWithAReturningStarter(WireMockServer nflverse) {
        waiverWeek(nflverse);
        stubCsv(nflverse, ROSTERS_2026_PATH, "nflverse/roster-weekly-waivers-returning.csv");
    }

    /**
     * Three played weeks, over which one tight end grows into a role,
     * one back takes a loaned one outright, one receiver clears the bar
     * in two weeks with a gap between them, and one back has not played
     * since week 2. The man ahead is designated to return, so only the
     * player's own share can tag anybody here.
     */
    public static void waiverWeekWithGrowingAndStaleShares(WireMockServer nflverse) {
        waiverWeekWithAReturningStarter(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-share-lanes.csv");
        stubCsv(nflverse, SNAPS_2026_PATH, "nflverse/snap-counts-share-lanes.csv");
    }

    /**
     * Three played weeks over which one back's receiving role grows, 10%,
     * 17% and then 19% of his team's targets, while he never plays more
     * than 44% of the snaps. Only his target share can tag him, and no
     * single week of it reaches the fast lane.
     */
    public static void waiverWeekWithAReceivingBack(WireMockServer nflverse) {
        waiverWeekWithAReturningStarter(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-receiving-back.csv");
        stubCsv(nflverse, SNAPS_2026_PATH, "nflverse/snap-counts-receiving-back.csv");
    }

    /**
     * The receiving back's quiet weeks, 10% and then 7% of the targets,
     * before one game at 21%. Only the fast target lane can tag him.
     */
    public static void waiverWeekWithAReceivingBackSpike(WireMockServer nflverse) {
        waiverWeekWithAReceivingBack(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-receiving-back-spike.csv");
    }

    /**
     * The same quiet weeks before one game at 19%, just under the fast
     * target lane, so nothing tags him.
     */
    public static void waiverWeekWithAReceivingBackNearSpike(WireMockServer nflverse) {
        waiverWeekWithAReceivingBack(nflverse);
        stubCsv(nflverse, STATS_2026_PATH,
                "nflverse/stats-player-week-receiving-back-near-spike.csv");
    }

    /**
     * The week before any game of the season is played. The newest
     * stats file the system can name is last season's final record, so
     * the earned-roles week sits in the 2025 asset instead of the 2026
     * one - the same big shares, all of them last December's.
     *
     * The 2026 asset stays stubbed and is never asked for, which is the
     * point: in this state the feed names last season's file, and the
     * scenario checks that no request for the current season's is made.
     */
    public static void waiverWeekBeforeAnyGameIsPlayed(WireMockServer nflverse) {
        waiverWeek(nflverse);
        beforeAnyGameIsPlayed(nflverse);
        stubCsv(nflverse, STATS_2025_PATH, "nflverse/stats-player-week-earned-roles.csv");
    }

    /**
     * The schedule as published before the season's first kickoff: every
     * 2026 game listed, none with a result. It is what tells the stats
     * and snap feeds that last season's file is still the newest record.
     */
    public static void beforeAnyGameIsPlayed(WireMockServer nflverse) {
        stubCsv(nflverse, SCHEDULE_PATH, "nflverse/games-preseason.csv");
    }

    /** The weekly-roster feed is gone, so no absence can be read either way. */
    public static void waiverWeekWithNoRosterStandings(WireMockServer nflverse) {
        waiverWeek(nflverse);
        nflverse.stubFor(get(urlEqualTo(ROSTERS_2026_PATH))
                .willReturn(aResponse().withStatus(404)));
    }

    /**
     * The 2025 and 2026 seasons as published on 2026-10-04: weeks 1 to 3
     * final, week 4 with only its Thursday game played, week 5 not yet
     * started. Trimmed to a few games a week, plus one 2024 game and one
     * 2025 playoff game that the feed must drop.
     */
    private static void schedule(WireMockServer nflverse) {
        stubJson(nflverse, SCHEDULE_RELEASE_PATH, "nflverse/release-schedules.json");
        stubCsv(nflverse, SCHEDULE_PATH, "nflverse/games.csv");
    }

    /**
     * The feeds as they stand after week 3, one row per team per week
     * against the schedule's games. The stats and snap counts hold every
     * final game, Thursday's week 4 game included, but the stats have no
     * Arizona line in week 3; the rosters run through week 5 but have
     * not yet listed New Orleans in week 4, who play on the Monday;
     * every team's newest depth chart is dated 30 September, inside
     * week 4's window, except Pittsburgh's, dated with a bare "2026-09-29"
     * on the Eastern day the window opens, and New Orleans', a week older.
     */
    public static void afterWeek3(WireMockServer nflverse) {
        healthy(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-2026-weeks.csv");
        stubCsv(nflverse, ROSTERS_2026_PATH, "nflverse/roster-weekly-2026-weeks.csv");
        stubCsv(nflverse, DEPTH_2026_PATH, "nflverse/depth-charts-2026-weeks.csv");
        stubCsv(nflverse, SNAPS_2026_PATH, "nflverse/snap-counts-2026-weeks.csv");
    }

    /**
     * The depth charts republished with a chart for New Orleans dated
     * inside week 4, a fullback on top of the back who was RB1 before,
     * and an older Green Bay chart from the week before on which its
     * back was RB2. Every team's newest chart but New Orleans' is the
     * one already held.
     */
    public static void depthChartsNewerForNewOrleans(WireMockServer nflverse) {
        stubJson(nflverse, DEPTH_RELEASE_PATH, "nflverse/release-depth-charts-refreshed.json");
        stubCsv(nflverse, DEPTH_2026_PATH, "nflverse/depth-charts-2026-weeks-newer.csv");
    }

    public static void depthChartsRerankedForAtlanta(WireMockServer nflverse) {
        stubJson(nflverse, DEPTH_RELEASE_PATH, "nflverse/release-depth-charts-refreshed.json");
        stubCsv(nflverse, DEPTH_2026_PATH, "nflverse/depth-charts-2026-weeks-reranked.csv");
    }

    /**
     * FTN's 2026 charting as published on 2026-10-03, trimmed to three
     * plays of each final game in the schedule fixture. Weeks 1 and 2
     * carry the bulk re-pull of 28 September, week 3 its own of 30
     * September, and week 4's Thursday game 3 October.
     */
    private static void ftnCharting(WireMockServer nflverse) {
        stubJson(nflverse, FTN_RELEASE_PATH, "nflverse/release-ftn-charting.json");
        stubCsv(nflverse, FTN_2026_PATH, "nflverse/ftn-charting-2026.csv");
    }

    /**
     * Last season's participation file as published on 2026-02-10, the
     * newest season file nflverse has. Trimmed to the first plays of
     * three 2025 regular-season games, Kansas City's weeks 1 and 3 among
     * them, and of one playoff game the feed must drop.
     */
    private static void participation(WireMockServer nflverse) {
        stubJson(nflverse, PARTICIPATION_RELEASE_PATH, "nflverse/release-pbp-participation.json");
        stubCsv(nflverse, PARTICIPATION_2025_PATH, "nflverse/pbp-participation-2025.csv");
    }

    /**
     * A 2026 play-by-play with enough dropbacks to rank quarterbacks, and a
     * player register that lists them.
     */
    public static void passingSeason(WireMockServer nflverse) {
        stubCsv(nflverse, PBP_2026_PATH, "nflverse/play-by-play-passing.csv");
        stubCsv(nflverse, PLAYERS_PATH, "nflverse/players-rankings.csv");
    }

    /** The participation file renamed the column that says man or zone. */
    public static void participationDrifted(WireMockServer nflverse) {
        stubCsv(nflverse, PARTICIPATION_2025_PATH, "nflverse/pbp-participation-2025-drifted.csv");
    }

    /**
     * FTN re-pulls weeks 1 and 2 in bulk: every one of their plays carries
     * a new date_pulled and nothing else about them changes. The same
     * release adds a fourth charted play to Atlanta at Green Bay in week 3.
     */
    public static void ftnRePulled(WireMockServer nflverse) {
        stubJson(nflverse, FTN_RELEASE_PATH, "nflverse/release-ftn-charting-repulled.json");
        stubCsv(nflverse, FTN_2026_PATH, "nflverse/ftn-charting-2026-repulled.csv");
    }

    /**
     * FTN's file as it lists a game before charting its passes: every pass
     * reads as neither catchable, dropped nor contested.
     */
    public static void ftnHasNotJudgedThePasses(WireMockServer nflverse) {
        stubJson(nflverse, FTN_RELEASE_PATH, "nflverse/release-ftn-charting-repulled.json");
        List<String> lines = Fixtures.read("nflverse/ftn-charting-usage.csv").lines().toList();
        List<String> header = List.of(lines.getFirst().split(","));
        stubBody(nflverse, FTN_2026_PATH, lines.stream().map(line -> {
            String[] cells = line.split(",", -1);
            if (!line.equals(lines.getFirst())) {
                for (String judged : List.of("is_catchable_ball", "is_drop",
                        "is_contested_ball")) {
                    cells[header.indexOf(judged)] = "FALSE";
                }
            }
            return String.join(",", cells);
        }).collect(Collectors.joining("\n")));
    }

    private static void nextGenStats(WireMockServer nflverse) {
        stubJson(nflverse, NGS_RELEASE_PATH, "nflverse/release-nextgen-stats.json");
        stubGzippedCsv(nflverse, NGS_PASSING_PATH, "nflverse/ngs-passing.csv");
        stubGzippedCsv(nflverse, NGS_RECEIVING_PATH, "nflverse/ngs-receiving.csv");
        stubGzippedCsv(nflverse, NGS_RUSHING_PATH, "nflverse/ngs-rushing.csv");
    }

    private static void usageSources(WireMockServer nflverse) {
        stubJson(nflverse, PBP_RELEASE_PATH, "nflverse/release-play-by-play.json");
        stubJson(nflverse, PLAYERS_RELEASE_PATH, "nflverse/release-players.json");
        stubJson(nflverse, EXPECTED_POINTS_RELEASE_PATH, "nflverse/release-ffopportunity.json");
        stubJson(nflverse, TRANSACTIONS_RELEASE_PATH, "nflverse/release-transactions.json");
        stubCsv(nflverse, TRANSACTIONS_2026_PATH, "nflverse/transactions-2026.csv");
        stubJson(nflverse, INJURIES_RELEASE_PATH, "nflverse/release-injuries.json");
        stubCsv(nflverse, INJURIES_2026_PATH, "nflverse/injuries-2026.csv");
        stubJson(nflverse, CONTRACTS_RELEASE_PATH, "nflverse/release-contracts.json");
        contracts(nflverse, Contract.rookie("00-0039040", "RB", 2023, 4).paidThrough(2026));
        stubCsv(nflverse, PBP_2026_PATH, "nflverse/play-by-play-usage.csv");
        stubCsv(nflverse, PBP_2025_PATH, "nflverse/play-by-play-usage.csv");
        stubCsv(nflverse, PLAYERS_PATH, "nflverse/players-usage.csv");
        stubCsv(nflverse, EXPECTED_POINTS_2026_PATH, "nflverse/ep-weekly-usage.csv");
        stubCsv(nflverse, EXPECTED_POINTS_2025_PATH, "nflverse/ep-weekly-usage.csv");
    }

    /**
     * Weeks 1 to 3 in Buffalo: James Cook plays 72% and 70% of the snaps,
     * then 38% in week 3 while Ray Davis takes his carries. The player
     * register joins Cook's snaps to his stats.
     */
    public static void jamesCooksRoleSlips(WireMockServer nflverse) {
        healthy(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-role-slip.csv");
        stubCsv(nflverse, SNAPS_2026_PATH, "nflverse/snap-counts-role-slip.csv");
        stubCsv(nflverse, PLAYERS_PATH, "nflverse/players-waivers.csv");
    }

    /**
     * The recorded weeks around two real moves, up to and including one
     * week: Marvin Harrison Jr.'s games for Arizona and Houston, and the
     * Eagles' running backs from week 14. Games after that week have no
     * result.
     */
    public static void rosterMovesThrough(WireMockServer nflverse, int week) {
        healthy(nflverse);
        stubCsv(nflverse, PLAYER_IDS_PATH, "nflverse/db-playerids-roster-moves.csv");
        stubBody(nflverse, STATS_2026_PATH, playedThrough(
                Fixtures.read("nflverse/stats-player-week-roster-moves.csv"), week));
        stubBody(nflverse, SCHEDULE_PATH, withResultsThrough(
                Fixtures.read("nflverse/games-roster-moves.csv"), week));
    }

    /**
     * This season's injury reports with one more player on them.
     *
     * @param practice his last practice as nflverse writes it, such as
     *        "Limited Participation in Practice"
     */
    public static void questionable(WireMockServer nflverse, int week, String team,
            String gsisId, String position, String injury, String practice) {
        injuryReport(nflverse, listed(week, team, gsisId, position, injury, "Questionable",
                practice));
    }

    /** Moves Saquon Barkley's placement on injured reserve to another day. */
    public static void barkleyReservedOn(WireMockServer nflverse, String day) {
        stubBody(nflverse, TRANSACTIONS_2026_PATH, Fixtures.read("nflverse/transactions-2026.csv")
                .replace("2026-12-23,reserve-list", day + ",reserve-list"));
    }

    /** Publishes the injury report with these {@link #listed} lines added. */
    public static void injuryReport(WireMockServer nflverse, String... lines) {
        stubBody(nflverse, INJURIES_2026_PATH, Fixtures.read("nflverse/injuries-2026.csv")
                + String.join("", lines));
    }

    public static String listed(int week, String team, String gsisId, String position,
            String injury, String status, String practice) {
        return "2026,REG,REG,%s,%d,%s,%s,,,,%s,,%s,%s,,%s\n".formatted(team, week, gsisId,
                position, injury, status, injury, practice);
    }

    /**
     * {@link #rosterMovesThrough} with the real 2025 and 2026 games of Alvin
     * Kamara, Travis Etienne and Kenneth Walker III.
     */
    public static void outlooksThrough(WireMockServer nflverse, int week) {
        rosterMovesThrough(nflverse, week);
        stubJson(nflverse, EXPECTED_POINTS_RELEASE_PATH, "nflverse/release-ffopportunity.json");
        stubCsv(nflverse, PLAYERS_PATH, "nflverse/players-outlook.csv");
        stubCsv(nflverse, EXPECTED_POINTS_2025_PATH, "nflverse/ep-weekly-outlook-2025.csv");
        stubBody(nflverse, EXPECTED_POINTS_2026_PATH, playedThrough(
                Fixtures.read("nflverse/ep-weekly-outlook-2026.csv"), week));
    }

    /** The real 2026 games of Ted Hurst III and Jonah Coleman up to a week. */
    public static void risingRookiesThrough(WireMockServer nflverse, int week) {
        stubBody(nflverse, STATS_2026_PATH, playedThrough(
                Fixtures.read("nflverse/stats-player-week-rising-rookies.csv"), week));
        stubBody(nflverse, SCHEDULE_PATH, withResultsThrough(
                Fixtures.read("nflverse/games-roster-moves.csv"), week));
        stubBody(nflverse, PLAYER_IDS_PATH, "sleeper_id,gsis_id,pfr_id,fantasypros_id,position\n"
                + "13317,00-0041048,NA,NA,WR\n13345,00-0041496,NA,NA,RB\n");
    }

    /** Publishes the id map, this season's games and the depth charts of made-up players. */
    static void pros(WireMockServer nflverse, String ids, String games, String depthCharts) {
        stubBody(nflverse, PLAYER_IDS_PATH, ids);
        stubBody(nflverse, STATS_2026_PATH, games);
        stubBody(nflverse, DEPTH_2026_PATH, depthCharts);
    }

    private static String playedThrough(String stats, int week) {
        List<String> lines = stats.lines().toList();
        int column = List.of(lines.getFirst().split(",")).indexOf("week");
        return lines.stream()
                .filter(line -> line.equals(lines.getFirst())
                        || Integer.parseInt(line.split(",")[column]) <= week)
                .collect(Collectors.joining("\n"));
    }

    private static String withResultsThrough(String games, int week) {
        List<String> lines = games.lines().toList();
        List<String> header = List.of(lines.getFirst().split(","));
        int weekColumn = header.indexOf("week");
        int result = header.indexOf("result");
        return lines.stream().map(line -> {
            String[] cells = line.split(",", -1);
            if (!line.equals(lines.getFirst()) && Integer.parseInt(cells[weekColumn]) > week) {
                cells[result] = "";
            }
            return String.join(",", cells);
        }).collect(Collectors.joining("\n"));
    }

    /** Says when nflverse last updated the contract file. Call it after the other stubs. */
    public static void contractsUpdated(WireMockServer nflverse, String at) {
        stubBody(nflverse, CONTRACTS_RELEASE_PATH, """
                {"assets": [{"name": "historical_contracts.parquet", "updated_at": "%s"}]}"""
                .formatted(at));
    }

    /** Publishes the contract file with these deals in it and no others. */
    public static void contracts(WireMockServer nflverse, Contract... deals) {
        nflverse.stubFor(get(urlEqualTo(CONTRACTS_PATH))
                .willReturn(aResponse().withBody(Contract.parquet(deals))));
    }

    private static void stubBody(WireMockServer nflverse, String path, String body) {
        nflverse.stubFor(get(urlEqualTo(path)).willReturn(aResponse().withBody(body)));
    }

    /**
     * The same weeks with Saquon Barkley in Ray Davis's place: 6 of his
     * team's 22 carries in each of weeks 1 and 2, then 14 of 21 in week 3.
     */
    public static void saquonBarkleysRoleGrows(WireMockServer nflverse) {
        jamesCooksRoleSlips(nflverse);
        nflverse.stubFor(get(urlEqualTo(PLAYER_IDS_PATH)).willReturn(aResponse()
                .withBody(Fixtures.read("nflverse/db-playerids-waivers.csv")
                        .replace("10005,00-0039875", "10005,NA")
                        .replace("4866,NA", "4866,00-0039875"))));
    }

    /**
     * The same weeks, except that in week 3 James Cook keeps 71% of the
     * snaps and his carries, and scores 2.6 points.
     */
    public static void jamesCookHasAQuietGame(WireMockServer nflverse) {
        healthy(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-quiet-game.csv");
        stubCsv(nflverse, SNAPS_2026_PATH, "nflverse/snap-counts-quiet-game.csv");
        stubCsv(nflverse, PLAYERS_PATH, "nflverse/players-waivers.csv");
    }

    /**
     * The Chargers' weeks 4 and 5 of 2026 as nflverse, FTN and
     * ffopportunity published them, every row real. Week 4 at Seattle is
     * held by every source. Week 5 is in the weekly stats alone: the
     * other files were trimmed to week 4, as if they had not caught up.
     */
    public static void chargersUsage(WireMockServer nflverse) {
        healthy(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-usage.csv");
        stubCsv(nflverse, SNAPS_2026_PATH, "nflverse/snap-counts-usage.csv");
        stubCsv(nflverse, FTN_2026_PATH, "nflverse/ftn-charting-usage.csv");
    }

    /**
     * Made-up Ravens and Chiefs weeks 1 to 5 of 2026. Baltimore is on bye in
     * week 3, and week 6 is still to play. Every source holds Baltimore's
     * games, so Likely's snaps, targets, air yards, red-zone and
     * first-read looks and expected points are all known. Next Gen lists
     * Likely for the season and weeks 4 and 5 only, and never lists Mark
     * Andrews. Travis Kelce fills out the tight-end rankings.
     */
    public static void isaiahLikelysSeason(WireMockServer nflverse) {
        healthy(nflverse);
        stubCsv(nflverse, SCHEDULE_PATH, "nflverse/games-likely.csv");
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-likely.csv");
        stubCsv(nflverse, SNAPS_2026_PATH, "nflverse/snap-counts-likely.csv");
        stubCsv(nflverse, PBP_2026_PATH, "nflverse/play-by-play-likely.csv");
        stubCsv(nflverse, FTN_2026_PATH, "nflverse/ftn-charting-likely.csv");
        stubCsv(nflverse, EXPECTED_POINTS_2026_PATH, "nflverse/ep-weekly-likely.csv");
        stubCsv(nflverse, PLAYERS_PATH, "nflverse/players-likely.csv");
        stubCsv(nflverse, PLAYER_IDS_PATH, "nflverse/db-playerids-likely.csv");
        stubGzippedCsv(nflverse, NGS_RECEIVING_PATH, "nflverse/ngs-receiving-likely.csv");
    }

    /** The snap release holds only the file built from Pro Football Reference. */
    public static void newSnapCountsUnpublished(WireMockServer nflverse) {
        stubJson(nflverse, SNAPS_RELEASE_PATH, "nflverse/release-snap-counts-without-new.json");
        stubCsv(nflverse, PFR_SNAPS_2026_PATH, "nflverse/snap-counts-2026.csv");
    }

    /** The schedule's release index is down, and no schedule has ever been read. */
    public static void scheduleUnavailable(WireMockServer nflverse) {
        nflverse.stubFor(get(urlEqualTo(SCHEDULE_RELEASE_PATH))
                .willReturn(aResponse().withStatus(503)));
    }

    /** The stats republished with San Francisco's week 2 rushing yards corrected. */
    public static void weeklyStatsCorrected(WireMockServer nflverse) {
        weeklyStatsRepublished(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-2026-weeks-corrected.csv");
    }

    /**
     * The stats republished with the same numbers, the rows and columns in
     * reverse order and nflverse's own fantasy points changed - a column
     * Otto never reads.
     */
    public static void weeklyStatsReordered(WireMockServer nflverse) {
        weeklyStatsRepublished(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-2026-weeks-reordered.csv");
    }

    /** The stats asset is republished again a day later, its bytes unchanged. */
    public static void weeklyStatsRepublishedAgain(WireMockServer nflverse) {
        stubJson(nflverse, STATS_RELEASE_PATH, "nflverse/release-stats-player-republished.json");
    }

    public static void weeklyStatsWithoutSanFranciscoWeek2(WireMockServer nflverse) {
        weeklyStatsRepublished(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-2026-weeks-dropped-sf.csv");
    }

    public static void weeklyStatsSanFranciscoWeek2ReturnsCorrected(WireMockServer nflverse) {
        weeklyStatsRepublishedAgain(nflverse);
        stubCsv(nflverse, STATS_2026_PATH, "nflverse/stats-player-week-2026-weeks-corrected.csv");
    }

    /** The weekly stats asset is republished: its timestamp moves forward. */
    public static void weeklyStatsRepublished(WireMockServer nflverse) {
        stubJson(nflverse, STATS_RELEASE_PATH, "nflverse/release-stats-player-refreshed.json");
    }

    public static void stubJson(WireMockServer server, String path, String fixture) {
        server.stubFor(get(urlEqualTo(path)).willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(Fixtures.read(fixture))));
    }

    /**
     * Serves a fixture compressed, as GitHub serves a {@code .csv.gz}
     * asset: gzip bytes in the body and no Content-Encoding header.
     */
    public static void stubGzippedCsv(WireMockServer server, String path, String fixture) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
            gzip.write(Fixtures.read(fixture).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.stubFor(get(urlEqualTo(path)).willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/octet-stream")
                .withBody(bytes.toByteArray())));
    }

    public static void stubCsv(WireMockServer server, String path, String fixture) {
        server.stubFor(get(urlEqualTo(path)).willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "text/csv")
                .withHeader("ETag", "\"" + fixture + "\"")
                .withBody(Fixtures.read(fixture))));
    }
}
