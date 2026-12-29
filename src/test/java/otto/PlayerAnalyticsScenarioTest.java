package otto;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

import otto.advice.EvidenceItem;
import otto.analytics.PlayerAnalytics;
import otto.harness.Fixtures;
import otto.harness.NflverseStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.DefenseVersusPositionBuilder;
import otto.nflverse.NflverseFeedService;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;

class PlayerAnalyticsScenarioTest extends WireSeamTest {

    private static final int WEEK = 6;
    private static final String LIKELY = "8150";
    private static final String HENRY = "3198";

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private DefenseVersusPositionBuilder defenseBuilder;

    @Autowired
    private PlayerAnalytics analytics;

    private void ravensSeasonPublished() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PLAYERS_PATH,
                "sleeper/players-nfl-likely.json", "players-v1");
        NflverseStubs.isaiahLikelysSeason(nflverse);
    }

    private void feedDown(String releasePath) {
        nflverse.stubFor(get(urlEqualTo(releasePath)).willReturn(aResponse().withStatus(503)));
    }

    private void download() {
        feeds.updateIfDue();
        defenseBuilder.build();
    }

    private List<EvidenceItem> evidence(String playerId, String name, String position) {
        return evidence(playerId, name, position, "BAL");
    }

    private List<EvidenceItem> evidence(String playerId, String name, String position,
            String team) {
        return analytics.forWeek(OptionalInt.of(WEEK), clock.instant())
                .about(playerId, name, position, team).evidence();
    }

    private static Map<String, String> facts(List<EvidenceItem> evidence, String id) {
        return evidence.stream()
                .filter(item -> item.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no " + id + " in " + evidence))
                .facts();
    }

    @Test
    void aPlayersBundleHoldsHisEfficiencyTrackingAndMatchup() {
        ravensSeasonPublished();
        download();

        List<EvidenceItem> likely = evidence(LIKELY, "Isaiah Likely", "TE");

        assertThat(facts(likely, "matchup-player-yards-per-target-8150"))
                .containsEntry("value", "7.3")
                .containsEntry("rank", "1st");
        assertThat(facts(likely, "matchup-next-gen-8150"))
                .containsEntry("averageSeparationYards", "3.10")
                .containsEntry("averageCushionYards", "6.40")
                .containsEntry("percentOfTeamAirYards", "17.20")
                .containsEntry("yardsAfterCatchAboveExpectedPerReception", "1.30");
        assertThat(facts(likely, "matchup-opponent-8150")).containsEntry("opponent", "DEN");
    }

    @Test
    void aPlayersUsageIncludesHisSnapShare() {
        ravensSeasonPublished();
        download();

        EvidenceItem snapShare = evidence(LIKELY, "Isaiah Likely", "TE").stream()
                .filter(item -> item.id().equals("matchup-player-snap-share-8150"))
                .findFirst()
                .orElseThrow();

        assertThat(snapShare.source()).contains("snap_counts");
        assertThat(snapShare.facts()).containsEntry("value", "66%").containsEntry("rank", "2nd");
    }

    @Test
    void aSnapShareOttoCannotReadIsAGapBesideHisKnownUsage() {
        ravensSeasonPublished();
        feedDown(NflverseStubs.SNAPS_RELEASE_PATH);
        download();

        List<EvidenceItem> likely = evidence(LIKELY, "Isaiah Likely", "TE");

        assertThat(facts(likely, "matchup-player-target-share-8150")).containsKey("value");
        assertThat(facts(likely, "unknown-8150")).containsEntry("usageRanks",
                "unknown: Otto can't rank his snap share from the stats it has stored");
    }

    @Test
    void aWeekHisSnapShareLeavesOutIsNamed() {
        ravensSeasonPublished();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.SNAPS_2026_PATH)).willReturn(aResponse()
                .withBody(withoutFixtureRows("nflverse/snap-counts-likely.csv",
                        "2026_05_BAL_HOU"))));
        download();

        List<EvidenceItem> likely = evidence(LIKELY, "Isaiah Likely", "TE");

        assertThat(facts(likely, "matchup-player-snap-share-8150"))
                .containsEntry("sample", "3 games");
        assertThat(facts(likely, "unknown-8150"))
                .containsEntry("snapShareWeeksLeftOut",
                        "unknown: Otto has no snap counts for him in week 5")
                .doesNotContainKey("targetAndCarryShareWeeksLeftOut");
    }

    @Test
    void aWeekHisTargetShareLeavesOutIsNamed() {
        ravensSeasonPublished();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_2026_PATH)).willReturn(aResponse()
                .withBody(withoutFixtureRows("nflverse/stats-player-week-likely.csv",
                        "2026,5,REG,BAL"))));
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "unknown-8150"))
                .containsEntry("targetAndCarryShareWeeksLeftOut",
                        "unknown: Otto has no targets or carries for him in week 5")
                .doesNotContainKey("snapShareWeeksLeftOut");
    }

    @Test
    void aPlayerWithNoPositionIsSaidToHaveNone() {
        ravensSeasonPublished();
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", null), "unknown-8150"))
                .containsEntry("usage", "unknown: Otto doesn't know his position");
    }

    @Test
    void storedSnapsThatCannotBeMatchedToHimAreNotSaidToBeMissing() {
        ravensSeasonPublished();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.PLAYERS_PATH)).willReturn(aResponse()
                .withBody(withCells("nflverse/players-likely.csv", "Derrick Henry",
                        Map.of("pfr_id", "")))));
        download();

        assertThat(facts(evidence(HENRY, "Derrick Henry", "RB"), "unknown-3198"))
                .containsEntry("usageRanks",
                        "unknown: Otto can't rank his snap share from the stats it has stored");
    }

    @Test
    void beforeThisSeasonsNextGenTotalsNobodyIsSaidToMissTheMinimum() throws IOException {
        ravensSeasonPublished();
        receivingLeaderboard(Fixtures.read("nflverse/ngs-receiving-likely.csv")
                .replaceAll("(?m)^2026,", "2025,"));
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "unknown-8150"))
                .containsEntry("nextGenStats",
                        "unknown: Next Gen Stats has no totals for this season yet");
    }

    @Test
    void aFeedThatIsDownIsUnknownWithItsReason() {
        ravensSeasonPublished();
        feedDown(NflverseStubs.NGS_RELEASE_PATH);
        download();

        List<EvidenceItem> likely = evidence(LIKELY, "Isaiah Likely", "TE");

        assertThat(facts(likely, "unknown-8150"))
                .containsEntry("nextGenStats", "unknown: Otto has no Next Gen Stats stored");
        assertThat(likely).extracting(EvidenceItem::id)
                .contains("matchup-player-target-share-8150")
                .doesNotContain("matchup-next-gen-8150");
    }

    @Test
    void withNothingStoredEveryKindOfFactIsUnknown() {
        assertThat(evidence(LIKELY, "Isaiah Likely", "TE")).singleElement()
                .satisfies(item -> {
                    assertThat(item.facts()).containsOnlyKeys("subject", "usage", "usageRanks",
                            "usageTrend", "situations", "teamPassRate", "targetsWhenBlitzed",
                            "lastSeasonDropbackShare", "estimatedRoutes", "personnelGroupings",
                            "efficiency", "quarterbackEfficiency", "bigPlays",
                            "expectedPoints", "nextGenStats", "ftnCharting",
                            "teamPlayCalling", "matchup", "bettingLine", "restOfSeasonSchedule");
                    assertThat(item.facts()).allSatisfy((fact, value) -> assertThat(value)
                            .startsWith(fact.equals("subject") ? "Isaiah Likely" : "unknown: "));
                });
    }

    @Test
    void aKickersBundleSaysOttoKeepsNoAnalyticsForHim() {
        ravensSeasonPublished();
        download();

        assertThat(evidence("59", "Justin Tucker", "K")).singleElement()
                .satisfies(item -> assertThat(item.facts()).containsEntry("usage",
                        "unknown: Otto keeps analytics only for QB, RB, WR and TE"));
    }

    @Test
    void figuresFromProFootballReferenceStayOut() {
        ravensSeasonPublished();
        download();

        List<EvidenceItem> henry = evidence(HENRY, "Derrick Henry", "RB");

        assertThat(henry).extracting(EvidenceItem::source)
                .isNotEmpty()
                .noneMatch(source -> source.contains("pfr_advstats"));
        assertThat(facts(henry, "matchup-player-carry-share-3198")).containsKey("value");
    }

    @Test
    void aPlayersOwnGamesGiveHisUsageTrendExpectedPointsAndFirstReads() {
        ravensSeasonPublished();
        download();

        List<EvidenceItem> likely = evidence(LIKELY, "Isaiah Likely", "TE");

        assertThat(facts(likely, "usage-season-8150"))
                .containsEntry("redZoneTargets", "5")
                .containsEntry("endZoneTargets", "3")
                .containsEntry("airYards", "191");
        assertThat(facts(likely, "usage-trend-8150")).containsEntry("targetShare",
                "20% in weeks 4 to 5, about the same as 16% in weeks 1 to 2");
        assertThat(facts(likely, "expected-points-8150"))
                .containsEntry("scoredPerGame", "11.7")
                .containsEntry("difference", "he has scored more than his chances were worth");
        assertThat(facts(likely, "first-reads-8150")).containsEntry("firstReadTargets", "10");
        assertThat(likely)
                .filteredOn(item -> item.id().matches("(usage|expected|first)-.*"))
                .hasSize(4)
                .allSatisfy(item -> assertThat(item.publishedAt()).isPresent());
    }

    @Test
    void aPlayersWorkByFormationComesWithItsSamples() {
        ravensSeasonPublished();
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "formations-8150"))
                .containsEntry("playActionTargets", "5 of his team's 5 (100%)")
                .doesNotContainKey("underCenterCarries");
        List<EvidenceItem> henry = evidence(HENRY, "Derrick Henry", "RB");
        assertThat(facts(henry, "formations-3198"))
                .containsEntry("underCenterCarries", "3 of his team's 3 (100%)")
                .containsEntry("against8OrMoreInTheBox", "9.0 yards a carry on 2 carries")
                .containsEntry("againstFewerInTheBox", "6.5 yards a carry on 2 carries");
        assertThat(henry).filteredOn(item -> item.id().equals("formations-3198"))
                .extracting(EvidenceItem::source)
                .containsExactly("nflverse:ftn_charting+pbp");
    }

    @Test
    void carriesWithNoYardsStoredGiveNoAverage() {
        ravensSeasonPublished();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.PBP_2026_PATH)).willReturn(aResponse()
                .withBody(blankColumn("nflverse/play-by-play-likely.csv", "rushing_yards"))));
        download();

        assertThat(facts(evidence(HENRY, "Derrick Henry", "RB"), "formations-3198"))
                .containsEntry("against8OrMoreInTheBox", "none with a box count and yards stored");
    }

    private static String blankColumn(String fixture, String column) {
        List<String> lines = Fixtures.read(fixture).lines().toList();
        int blank = List.of(lines.getFirst().split(",")).indexOf(column);
        return lines.stream().map(line -> {
            String[] cells = line.split(",", -1);
            cells[blank] = line.equals(lines.getFirst()) ? column : "";
            return String.join(",", cells);
        }).collect(Collectors.joining("\n"));
    }

    @Test
    void howHisTeamCallsPlaysComesBesideTheLeague() {
        ravensSeasonPublished();
        download();

        assertThat(facts(evidence(HENRY, "Derrick Henry", "RB"), "play-calling-3198"))
                .containsEntry("motion", "31% of 26 plays, league 31%")
                .containsEntry("runPassOptions", "4% of 26 plays, league 4%")
                .containsEntry("playAction", "23% of 22 dropbacks, league 23%")
                .containsEntry("gamesCharted", "4 of 4");
    }

    @Test
    void aQuarterbackAndABackAreToldHowTheirLineAndTheFrontTheyFacePlay() {
        ravensSeasonPublished();
        download();
        PlayerAnalytics.Week weekFour = analytics.forWeek(OptionalInt.of(4), clock.instant());

        List<EvidenceItem> jackson = weekFour.about("4881", "Lamar Jackson", "QB", "BAL")
                .evidence();
        List<EvidenceItem> henry = weekFour.about(HENRY, "Derrick Henry", "RB", "BAL")
                .evidence();

        assertThat(facts(jackson, "matchup-offensive-line-4881")).isEqualTo(Map.of(
                "team", "BAL",
                "sacked", "4% on 28 dropbacks, 1st of 1 (weeks 2 to 5: 4%)",
                "hitOrSacked", "11% on 28 dropbacks, 1st of 1 (weeks 2 to 5: 9%)",
                "hitOrSackedByFourRushersOrFewer", "9% of 22 dropbacks, league 9%",
                "rankMeaning", "1st is the best line, the last the worst",
                "weeks", "weeks 1 to 5 of 2026"));
        assertThat(facts(jackson, "matchup-defensive-front-4881"))
                .containsEntry("defense", "PIT")
                .containsEntry("hitsOrSacks",
                        "13% on 8 dropbacks, 🔴 2nd of 4 (weeks 2 to 5: 13%)")
                .containsEntry("passRushersPerDropback", "4.0, league 4.0")
                .containsEntry("recentBlitzRate", "weeks 2 to 5: 0% of 6 dropbacks");
        assertThat(facts(henry, "matchup-offensive-line-3198"))
                .containsEntry("runsStuffed", "0% on 10 carries, 1st of 1 (weeks 2 to 5: 0%)")
                .containsEntry("lineYardsPerCarry",
                        "4.3 on 10 carries, 1st of 1 (weeks 2 to 5: 4.4)");
        assertThat(facts(henry, "matchup-defensive-front-3198"))
                .containsEntry("lineYardsAllowedPerCarry",
                        "7.0 on 2 carries, 🔴 4th of 4 (weeks 2 to 5: 7.0)")
                .containsEntry("runsWith8OrMoreInTheBox",
                        "0% on 1 carry, 🔴 3rd of 4 (weeks 2 to 5: 0%)");
        assertThat(weekFour.about(LIKELY, "Isaiah Likely", "TE", "BAL").evidence())
                .extracting(EvidenceItem::id)
                .doesNotContain("matchup-offensive-line-8150", "matchup-defensive-front-8150");
    }

    @Test
    void aFrontOrLineNoStoredPlayShowsIsAGap() {
        ravensSeasonPublished();
        feedDown(NflverseStubs.PBP_RELEASE_PATH);
        download();

        assertThat(facts(evidence(HENRY, "Derrick Henry", "RB"), "unknown-3198"))
                .containsEntry("offensiveLine",
                        "unknown: Otto has no plays stored that show how BAL's line plays")
                .containsEntry("defensiveFront",
                        "unknown: Otto has no plays stored that show how DEN's front plays");
    }

    @Test
    void withoutFtnsChartingHisTeamsPlayCallingIsUnknown() {
        ravensSeasonPublished();
        feedDown(NflverseStubs.FTN_RELEASE_PATH);
        download();

        List<EvidenceItem> likely = evidence(LIKELY, "Isaiah Likely", "TE");

        assertThat(facts(likely, "unknown-8150")).containsEntry("teamPlayCalling",
                "unknown: Otto has no FTN charting stored for his team this season");
        assertThat(likely).extracting(EvidenceItem::id)
                .doesNotContain("formations-8150", "play-calling-8150");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            8150 | Isaiah Likely | TE | targets | 9  | targetShare | 26% in weeks 4 to 5, up from 16% in weeks 1 to 2, but it's too early to tell if his role changed
            8150 | Isaiah Likely | TE | targets | 16 | targetShare | 38% in weeks 4 to 5, up from 16% in weeks 1 to 2
            3198 | Derrick Henry | RB | carries | 10 | carryShare  | 56% in weeks 4 to 5, down from 71% in weeks 1 to 2, but it's too early to tell if his role changed
            3198 | Derrick Henry | RB | carries | 5  | carryShare  | 38% in weeks 4 to 5, down from 71% in weeks 1 to 2
            """)
    void aShareIsSaidToHaveMovedOnlyWhenLuckRarelyMovesItThatFar(String playerId, String name,
            String position, String column, String inEachLatestGame, String fact, String trend) {
        ravensSeasonPublished();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_2026_PATH)).willReturn(aResponse()
                .withBody(withCells(Fixtures.read("nflverse/stats-player-week-likely.csv"),
                        inWeeks(name, "[45]"), Map.of(column, inEachLatestGame)))));
        download();

        assertThat(facts(evidence(playerId, name, position), "usage-trend-" + playerId))
                .containsEntry(fact, trend);
    }

    @Test
    void aShareThatMovesExactlyEightPointsHasMoved() {
        ravensSeasonPublished();
        String stats = Fixtures.read("nflverse/stats-player-week-likely.csv");
        stats = withCells(stats, line -> line.contains(",BAL,"), Map.of("targets", "0"));
        stats = withTargets(stats, "Isaiah Likely", "[12]", "4");
        stats = withTargets(stats, "Zay Flowers", "[12]", "21");
        stats = withTargets(stats, "Isaiah Likely", "[45]", "6");
        stats = withTargets(stats, "Zay Flowers", "[45]", "19");
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_2026_PATH))
                .willReturn(aResponse().withBody(stats)));
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "usage-trend-8150"))
                .containsEntry("targetShare", "24% in weeks 4 to 5, up from 16% in weeks 1 to 2, "
                        + "but it's too early to tell if his role changed");
    }

    @Test
    void aReceiversGoalLineWorkCreditsOnlyThePlayByPlay() {
        ravensSeasonPublished();
        download();

        assertThat(evidence(LIKELY, "Isaiah Likely", "TE"))
                .filteredOn(item -> item.id().equals("usage-season-8150"))
                .extracting(EvidenceItem::source)
                .containsExactly("nflverse:pbp");
    }

    @Test
    void aRunnersCarriesNameTheirOwnWeeksWhenThePlayByPlayIsBehind() {
        ravensSeasonPublished();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.PBP_2026_PATH)).willReturn(aResponse()
                .withBody(withoutFixtureRows("nflverse/play-by-play-likely.csv", "2026_05_"))));
        download();

        List<EvidenceItem> henry = evidence(HENRY, "Derrick Henry", "RB");

        assertThat(facts(henry, "carries-3198"))
                .containsEntry("carries", "82 of his team's 115")
                .containsEntry("weeks", "weeks 1 to 5 of 2026");
        assertThat(facts(henry, "usage-season-3198"))
                .containsEntry("weeks", "weeks 1 to 4 of 2026");
    }

    @Test
    void aQuarterbackWithNoGamesHasNoGapsAboutAPassCatchersRole() {
        ravensSeasonPublished();
        feedDown(NflverseStubs.STATS_RELEASE_PATH);
        download();

        assertThat(facts(evidence("4881", "Lamar Jackson", "QB"), "unknown-4881"))
                .containsKey("expectedPoints")
                .doesNotContainKeys("usageTrend", "ftnCharting");
    }

    @Test
    void aGapInOneFactLeavesTheRestOfItsKindKnown() {
        ravensSeasonPublished();
        feedDown(NflverseStubs.PBP_RELEASE_PATH);
        download();

        List<EvidenceItem> likely = evidence(LIKELY, "Isaiah Likely", "TE");

        assertThat(facts(likely, "matchup-player-target-share-8150")).containsKey("value");
        assertThat(facts(likely, "unknown-8150"))
                .containsEntry("goalLineAndDownfieldWork",
                        "unknown: Otto has no play-by-play stored for his games")
                .doesNotContainKey("usage");
    }

    @Test
    void aTrendComparesOnlyHisShares() {
        ravensSeasonPublished();
        download();

        List<EvidenceItem> henry = evidence(HENRY, "Derrick Henry", "RB");

        assertThat(facts(henry, "usage-trend-3198"))
                .containsOnlyKeys("targetShare", "carryShare", "snapShare", "subject");
        assertThat(henry).filteredOn(item -> item.id().equals("usage-trend-3198"))
                .extracting(EvidenceItem::source)
                .containsExactly("nflverse:stats_player+snap_counts");
    }

    @Test
    void aTrendNamesOnlyTheWeeksItCounted() {
        ravensSeasonPublished();
        statsWithoutRavensWeek(5);
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "usage-trend-8150"))
                .containsEntry("targetShare",
                        "18% in week 4, about the same as 16% in weeks 1 to 2");
    }

    @Test
    void aTrendNamesAWeekMissingFromTheMiddleOfAStretch() {
        ravensSeasonPublished();
        statsWithoutRavensWeek(2);
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "usage-trend-8150"))
                .extractingByKey("targetShare", STRING)
                .contains("in week 5, ")
                .endsWith(" in weeks 1 to 4 (without week 2)");
    }

    @Test
    void aTrendWithTooFewStoredGamesDoesNotSayHeHasNotPlayed() {
        ravensSeasonPublished();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_2026_PATH)).willReturn(aResponse()
                .withBody(withoutRows(withoutRows(withoutRows(
                        Fixtures.read("nflverse/stats-player-week-likely.csv"),
                        "2026,2,REG,BAL"), "2026,4,REG,BAL"), "2026,5,REG,BAL"))));
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "unknown-8150"))
                .containsEntry("usageTrend", "unknown: Otto has targets and carries stored for "
                        + "fewer than two of his games this season");
    }

    @Test
    void aWeekASourceMissesInTheMiddleOfTheSeasonIsNamed() {
        ravensSeasonPublished();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.PBP_2026_PATH)).willReturn(aResponse()
                .withBody(withoutFixtureRows("nflverse/play-by-play-likely.csv", "2026_04_"))));
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.EXPECTED_POINTS_2026_PATH))
                .willReturn(aResponse().withBody(
                        withoutFixtureRows("nflverse/ep-weekly-likely.csv", "2026_04_"))));
        download();

        List<EvidenceItem> likely = evidence(LIKELY, "Isaiah Likely", "TE");

        assertThat(List.of("usage-season-8150", "expected-points-8150", "first-reads-8150"))
                .allSatisfy(id -> assertThat(facts(likely, id))
                        .containsEntry("weeks", "weeks 1 to 5 of 2026 (without week 4)"));
        assertThat(facts(likely, "unknown-8150"))
                .containsEntry("goalLineAndDownfieldWeeksLeftOut",
                        "unknown: Otto has no play-by-play for him in week 4")
                .containsEntry("expectedPointsWeeksLeftOut",
                        "unknown: Otto has no expected fantasy points for him in week 4")
                .containsEntry("firstReadWeeksLeftOut",
                        "unknown: Otto has no first-read charting for him in week 4");
    }

    @Test
    void aQuarterbacksMissingCarriesAreAGap() {
        ravensSeasonPublished();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_2026_PATH)).willReturn(aResponse()
                .withBody(withoutFixtureRows("nflverse/stats-player-week-likely.csv",
                        ",REG,BAL"))));
        download();

        assertThat(facts(evidence("4881", "Lamar Jackson", "QB"), "unknown-4881"))
                .containsEntry("carries", "unknown: Otto has no carries stored for his games");
    }

    @Test
    void aWeekAQuarterbacksCarriesLeaveOutIsNamed() {
        ravensSeasonPublished();
        statsWithoutRavensWeek(2);
        download();

        List<EvidenceItem> jackson = evidence("4881", "Lamar Jackson", "QB");

        assertThat(facts(jackson, "carries-4881"))
                .containsEntry("weeks", "weeks 1 to 5 of 2026 (without week 2)");
        assertThat(facts(jackson, "unknown-4881")).containsEntry("carryWeeksLeftOut",
                "unknown: Otto has no carries for him in week 2");
    }

    @Test
    void aQuarterbacksCarriesOutlastAMissingPlayByPlay() {
        ravensSeasonPublished();
        feedDown(NflverseStubs.PBP_RELEASE_PATH);
        download();

        assertThat(facts(evidence("4881", "Lamar Jackson", "QB"), "carries-4881"))
                .containsEntry("carries", "30 of his team's 115");
    }

    @Test
    void aPlayerWhoMatchedHisChancesDidNotOutscoreThem() {
        ravensSeasonPublished();
        download();

        assertThat(facts(evidence("5012", "Mark Andrews", "TE"), "expected-points-5012"))
                .containsEntry("scoredPerGame", "0.0")
                .containsEntry("chancesWereWorthPerGame", "0.0")
                .containsEntry("difference",
                        "he has scored about as much as his chances were worth");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            PBP | Otto has no play-by-play stored for his games
            FTN | Otto has no FTN charting stored for his games
            """)
    void missingFirstReadsNameTheSourceThatIsMissing(String down, String reason) {
        ravensSeasonPublished();
        feedDown(down.equals("PBP") ? NflverseStubs.PBP_RELEASE_PATH
                : NflverseStubs.FTN_RELEASE_PATH);
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "unknown-8150"))
                .containsEntry("ftnCharting", "unknown: " + reason);
    }

    @Test
    void lastSeasonsWorkIsNotCalledThisSeasons() {
        ravensSeasonPublished();
        NflverseStubs.beforeAnyGameIsPlayed(nflverse);
        Map.of(NflverseStubs.STATS_2025_PATH, "nflverse/stats-player-week-likely.csv",
                NflverseStubs.PBP_2025_PATH, "nflverse/play-by-play-likely.csv")
                .forEach((path, fixture) -> nflverse.stubFor(get(urlEqualTo(path)).willReturn(
                        aResponse().withBody(Fixtures.read(fixture).replace("2026", "2025")))));
        download();

        List<EvidenceItem> likely = evidence(LIKELY, "Isaiah Likely", "TE");

        assertThat(likely).filteredOn(item -> item.id().equals("usage-season-8150"))
                .singleElement()
                .satisfies(item -> assertThat(item.scoringBasis())
                        .isEqualTo("his work near the goal line and downfield last season"));
        assertThat(facts(likely, "unknown-8150")).containsEntry("usageTrend",
                "unknown: Otto has targets and carries stored for fewer than two of his games "
                        + "this season");
    }

    @Test
    void aQuarterbackHasNoTrend() {
        ravensSeasonPublished();
        download();

        List<EvidenceItem> jackson = evidence("4881", "Lamar Jackson", "QB");

        assertThat(jackson).extracting(EvidenceItem::id)
                .contains("expected-points-4881")
                .doesNotContain("usage-trend-4881");
        assertThat(facts(jackson, "unknown-4881")).doesNotContainKey("usageTrend");
    }

    @Test
    void missingExpectedPointsAreAGap() {
        ravensSeasonPublished();
        feedDown(NflverseStubs.EXPECTED_POINTS_RELEASE_PATH);
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "unknown-8150"))
                .containsEntry("expectedPoints",
                        "unknown: Otto has no expected fantasy points stored for his games");
    }

    @Test
    void aQuarterbackWhoseOnlyUsageRankIsProFootballReferencesHasAUsageGap() {
        ravensSeasonPublished();
        NflverseStubs.pressureSeason(nflverse);
        download();

        List<EvidenceItem> love = evidence("8135", "Jordan Love", "QB", "GB");

        assertThat(facts(love, "unknown-8135")).containsEntry("usageRanks",
                "unknown: Otto ranks quarterbacks on no usage stat");
        assertThat(love).extracting(EvidenceItem::source)
                .noneMatch(source -> source.contains("pfr_advstats"));
    }

    @Test
    void lastSeasonsShareDoesNotHideThisSeasonsMissingUsage() {
        ravensSeasonPublished();
        feedDown(NflverseStubs.STATS_RELEASE_PATH);
        download();

        List<EvidenceItem> kelce = evidence("1466", "Travis Kelce", "TE", "KC");

        assertThat(facts(kelce, "matchup-last-season-dropback-share-1466"))
                .containsKey("dropbackShare");
        assertThat(facts(kelce, "unknown-1466")).containsEntry("usageRanks",
                "unknown: Otto can't rank his target share or targets per game or snap share "
                        + "from the stats it has stored");
    }

    @Test
    void anOpponentNoStoredSourceCoversHasAGapForEachFactAboutHisDefense() {
        ravensSeasonPublished();
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "unknown-8150"))
                .containsEntry("defenseRanks",
                        "unknown: Otto can't rank DEN's fantasy points allowed per game "
                                + "from the stats it has stored")
                .containsEntry("lastSeasonCoverage",
                        "unknown: no stored source has how DEN covered last season")
                .containsKey("defensiveStarters");
    }

    @Test
    void aPlayerTheIdMapCannotReachIsNotSaidToMissAQualifyingMinimum() {
        ravensSeasonPublished();
        feedDown(NflverseStubs.PLAYER_IDS_PATH);
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "unknown-8150"))
                .containsEntry("nextGenStats",
                        "unknown: Otto can't match him to nflverse's player ids")
                .containsEntry("usageRanks",
                        "unknown: Otto can't match him to nflverse's player ids");
    }

    @Test
    void aFreeAgentsGapsSayHeHasNoTeam() {
        ravensSeasonPublished();
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE", null), "unknown-8150"))
                .containsEntry("matchup", "unknown: he has no NFL team")
                .containsEntry("restOfSeasonSchedule", "unknown: he has no NFL team")
                .containsEntry("targetsWhenBlitzed", "unknown: he has no NFL team");
    }

    @Test
    void aRunnerWithNoTargetsHasAGapForHisYardsPerTargetOnly() {
        ravensSeasonPublished();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_2026_PATH)).willReturn(aResponse()
                .withBody(withCells("nflverse/stats-player-week-likely.csv", "Derrick Henry",
                        Map.of("targets", "0", "receptions", "0", "receiving_yards", "0")))));
        download();

        List<EvidenceItem> henry = evidence(HENRY, "Derrick Henry", "RB");

        assertThat(facts(henry, "matchup-player-yards-per-carry-3198")).containsKey("value");
        assertThat(facts(henry, "unknown-3198")).containsEntry("efficiency",
                "unknown: Otto can't rank his yards per target from the stats it has stored");
    }

    @Test
    void aFigureNextGenStatsLeftBlankSaysSo() throws IOException {
        ravensSeasonPublished();
        receivingLeaderboard(withCells("nflverse/ngs-receiving-likely.csv", "Isaiah Likely",
                Map.of("percent_share_of_intended_air_yards", "")));
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "matchup-next-gen-8150"))
                .containsEntry("percentOfTeamAirYards",
                        "unknown: Next Gen Stats left it blank")
                .containsEntry("averageSeparationYards", "3.10");
    }

    private void receivingLeaderboard(String csv) throws IOException {
        ByteArrayOutputStream zipped = new ByteArrayOutputStream();
        try (GZIPOutputStream zip = new GZIPOutputStream(zipped)) {
            zip.write(csv.getBytes(StandardCharsets.UTF_8));
        }
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.NGS_RECEIVING_PATH))
                .willReturn(aResponse().withBody(zipped.toByteArray())));
    }

    private void statsWithoutRavensWeek(int week) {
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_2026_PATH)).willReturn(aResponse()
                .withBody(withoutFixtureRows("nflverse/stats-player-week-likely.csv",
                        "2026,%d,REG,BAL".formatted(week)))));
    }

    private static String withoutFixtureRows(String fixture, String text) {
        return withoutRows(Fixtures.read(fixture), text);
    }

    private static String withoutRows(String csv, String text) {
        return csv.lines()
                .filter(line -> !line.contains(text))
                .collect(Collectors.joining("\n", "", "\n"));
    }

    private static String withCells(String fixture, String player, Map<String, String> cells) {
        return withCells(Fixtures.read(fixture), line -> line.contains(player), cells);
    }

    private static String withTargets(String stats, String player, String weeks, String targets) {
        return withCells(stats, inWeeks(player, weeks), Map.of("targets", targets));
    }

    private static Predicate<String> inWeeks(String player, String weeks) {
        return line -> line.contains(player) && line.matches(".*,2026," + weeks + ",REG,.*");
    }

    private static String withCells(String csv, Predicate<String> rows,
            Map<String, String> cells) {
        List<String> lines = csv.lines().toList();
        List<String> header = List.of(lines.getFirst().split(","));
        return lines.stream()
                .map(line -> {
                    if (!rows.test(line)) {
                        return line;
                    }
                    String[] row = line.split(",", -1);
                    cells.forEach((column, value) -> row[header.indexOf(column)] = value);
                    return String.join(",", row);
                })
                .collect(Collectors.joining("\n", "", "\n"));
    }

    @Test
    void aQuarterbacksEfficiencyIsGivenForTheSeasonAndTheLastFourWeeks() {
        ravensSeasonPublished();
        download();

        assertThat(facts(evidence("4881", "Lamar Jackson", "QB"), "passing-efficiency-4881"))
                .containsEntry("epaPerDropback", "0.41 expected points on 28 dropbacks")
                .containsEntry("epaPerDropbackLastFourWeeks",
                        "0.32 expected points on 23 dropbacks")
                .containsEntry("epaPerDropbackRank", "none: a rank needs at least 70 dropbacks")
                .containsEntry("completionPercentageOverExpected",
                        "-3.0 percentage points on 26 throws")
                .containsEntry("weeks", "weeks 1 to 5 of 2026")
                .containsEntry("lastFourWeeks", "weeks 2 to 5");
    }

    @Test
    void aPassCatchersFactsSayHowEfficientHisQuarterbackIsWithoutNamingHim() {
        ravensSeasonPublished();
        download();

        EvidenceItem quarterback = evidence(LIKELY, "Isaiah Likely", "TE").stream()
                .filter(item -> item.id().equals("quarterback-efficiency-8150"))
                .findFirst().orElseThrow();

        assertThat(quarterback.source()).isEqualTo("nflverse:pbp");
        assertThat(quarterback.facts())
                .containsEntry("epaPerDropback", "0.41 expected points on 28 dropbacks")
                .containsEntry("subject", "Isaiah Likely");
        assertThat(quarterback.facts().values()).noneMatch(value -> value.contains("Jackson"));
    }

    @Test
    void aQuarterbackWhoQualifiesIsRanked() {
        ravensSeasonPublished();
        NflverseStubs.pressureSeason(nflverse);
        download();

        assertThat(facts(evidence("8135", "Jordan Love", "QB", "GB"), "passing-efficiency-8135"))
                .containsEntry("epaPerDropback", "0.20 expected points on 132 dropbacks")
                .containsEntry("epaPerDropbackRank",
                        "2nd of 4 quarterbacks with at least 42 dropbacks")
                .doesNotContainKey("epaPerDropbackLastFourWeeks");
    }

    @Test
    void aReceiversTargetDepthAndExplosivePlaysAreGivenForTheSeasonAndTheLastFourWeeks() {
        ravensSeasonPublished();
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "big-plays-8150"))
                .containsEntry("averageDepthOfTarget", "8.7 yards on 22 targets")
                .containsEntry("averageDepthOfTargetLastFourWeeks", "9.2 yards on 18 targets")
                .containsEntry("averageDepthOfTargetRank",
                        "1st of 1 tight ends with at least 10 targets")
                .containsEntry("explosivePlays", "4 in 4 games")
                .containsEntry("explosivePlaysLastFourWeeks", "2 in 3 games")
                .containsEntry("weeks", "weeks 1 to 5 of 2026");
    }

    @Test
    void aBacksExplosivePlaysComeWithoutATargetDepth() {
        ravensSeasonPublished();
        download();

        assertThat(facts(evidence("3198", "Derrick Henry", "RB"), "big-plays-3198"))
                .containsEntry("explosivePlays", "3 in 4 games")
                .containsEntry("explosivePlaysLastFourWeeks", "2 in 3 games")
                .doesNotContainKey("averageDepthOfTarget");
    }

    @Test
    void aPlayerNflverseListsAtAnotherPositionIsNotToldHeFellShortOfASample() {
        ravensSeasonPublished();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_2026_PATH)).willReturn(aResponse()
                .withBody(Fixtures.read("nflverse/stats-player-week-likely.csv")
                        .replace("Isaiah Likely,TE,TE", "Isaiah Likely,CB,DB"))));
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "big-plays-8150"))
                .containsEntry("averageDepthOfTargetRank",
                        "none: nflverse doesn't list him among the tight ends it ranks");
    }

    @Test
    void aReceiversThirdDownTwoMinuteAndGoalLineRoleIsGivenAsAShareOfHisTeams() {
        ravensSeasonPublished();
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "situations-8150"))
                .containsEntry("thirdDownTargets", "3 of his team's 7 (43%)")
                .containsEntry("thirdDownTargetsLastFourWeeks", "2 of his team's 5 (40%)")
                .containsEntry("thirdDownTargetShareRank",
                        "1st of 1 tight ends with at least 3 third-down targets")
                .containsEntry("twoMinuteTargets", "3 of his team's 4 (75%)")
                .containsEntry("twoMinuteTargetsLastFourWeeks", "2 of his team's 3 (67%)")
                .containsEntry("inside10Targets", "2 of his team's 3 (67%)")
                .containsEntry("goalLineTargets", "none: his team had none")
                .doesNotContainKey("goalLineCarries");
    }

    @Test
    void aBacksGoalLineCarriesAreGivenAsAShareOfHisTeams() {
        ravensSeasonPublished();
        download();

        assertThat(facts(evidence("3198", "Derrick Henry", "RB"), "situations-3198"))
                .containsEntry("inside10Carries", "3 of his team's 5 (60%)")
                .containsEntry("goalLineCarries", "2 of his team's 4 (50%)")
                .containsEntry("goalLineCarriesLastFourWeeks", "1 of his team's 2 (50%)");
        assertThat(facts(evidence("4881", "Lamar Jackson", "QB"), "situations-4881"))
                .containsEntry("goalLineCarries", "2 of his team's 4 (50%)")
                .doesNotContainKey("thirdDownTargets");
    }

    @Test
    void howPassHeavyHisTeamIsIsGivenForTheSeasonAndTheLastFourWeeks() {
        ravensSeasonPublished();
        download();

        assertThat(facts(evidence(LIKELY, "Isaiah Likely", "TE"), "team-pass-rate-8150"))
                .containsEntry("passRateOverExpected", "+16.2% on 26 neutral plays")
                .containsEntry("passRateOverExpectedRank", "1st of 1 teams")
                .containsEntry("passRateOverExpectedLastFourWeeks", "+22.4% on 19 neutral plays")
                .containsEntry("weeks", "weeks 1 to 5 of 2026")
                .containsEntry("lastFourWeeks", "weeks 2 to 5")
                .hasEntrySatisfying("meaning", meaning -> assertThat(meaning)
                        .contains("win probability of 20% to 80%"));
    }
}
