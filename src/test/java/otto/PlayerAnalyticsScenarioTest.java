package otto;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.advice.EvidenceItem;
import otto.analytics.PlayerAnalytics;
import otto.harness.NflverseStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.DefenseVersusPositionBuilder;
import otto.nflverse.NflverseFeedService;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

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
        return analytics.forWeek(OptionalInt.of(WEEK), clock.instant())
                .about(playerId, name, position, "BAL").evidence();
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
                    assertThat(item.facts()).containsOnlyKeys("subject", "usageRanks",
                            "efficiency", "nextGenStats", "matchup", "defenseRanks",
                            "restOfSeasonSchedule");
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
                .noneMatch(source -> source.contains("pfr_advstats")
                        || source.contains("snap_counts"));
        assertThat(facts(henry, "matchup-player-carry-share-3198")).containsKey("value");
    }
}
