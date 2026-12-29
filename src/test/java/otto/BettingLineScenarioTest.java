package otto;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.advice.EvidenceItem;
import otto.analytics.PlayerAnalytics;
import otto.harness.Fixtures;
import otto.harness.NflverseStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.matchup.MatchupFacts;
import otto.nflverse.NflverseFeedService;
import otto.nflverse.NflverseStore;
import otto.nflverse.Schedule;
import otto.storage.JsonStore;
import otto.storage.OttoJson;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

class BettingLineScenarioTest extends WireSeamTest {

    private static final String SCHEDULE = "nflverse/games-week-2-ahead.csv";

    private static final Instant AFTER_THE_THURSDAY_KICKOFF =
            Instant.parse("2026-09-18T00:16:00Z");

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private NflverseStore nflverseStore;

    @Autowired
    private PlayerAnalytics analytics;

    @Autowired
    private MatchupFacts matchups;

    @Autowired
    private JsonStore store;

    @BeforeEach
    void weekTwoIsAhead() {
        SleeperStubs.healthyInSeason(sleeper);
        NflverseStubs.healthy(nflverse);
        NflverseStubs.stubCsv(nflverse, NflverseStubs.SCHEDULE_PATH, SCHEDULE);
    }

    private Schedule.Game game(String gameId) {
        return nflverseStore.schedule().orElseThrow().rows().stream()
                .filter(game -> game.gameId().equals(gameId))
                .findFirst().orElseThrow();
    }

    private List<EvidenceItem> evidence(String id, String name, String position, String team) {
        return analytics.forWeek(OptionalInt.of(2), clock.instant())
                .about(id, name, position, team).evidence();
    }

    private static Map<String, String> facts(List<EvidenceItem> evidence, String id) {
        return evidence.stream().filter(item -> item.id().equals(id)).findFirst()
                .orElseThrow(() -> new AssertionError("no " + id + " in " + evidence)).facts();
    }

    @Test
    void aPositiveSpreadFavorsTheHomeTeam() {
        feeds.updateIfDue();

        Schedule.Game lionsAtBills = game("2026_02_DET_BUF");
        assertThat(lionsAtBills.favoredBy("BUF")).hasValue(5.5);
        assertThat(lionsAtBills.impliedTotal("BUF")).hasValue(30);
        assertThat(lionsAtBills.impliedTotal("DET")).hasValue(24.5);

        Schedule.Game packersAtJets = game("2026_02_GB_NYJ");
        assertThat(packersAtJets.favoredBy("GB")).hasValue(3.5);
        assertThat(packersAtJets.impliedTotal("GB")).hasValue(24);
        assertThat(packersAtJets.impliedTotal("NYJ")).hasValue(20.5);
    }

    @Test
    void aPlayersBundleHoldsWhatHisTeamIsImpliedFor() {
        feeds.updateIfDue();

        EvidenceItem line = evidence("8138", "James Cook", "RB", "BUF").stream()
                .filter(item -> item.id().equals("matchup-betting-line-8138"))
                .findFirst().orElseThrow();

        assertThat(line.facts()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "impliedTeamTotal", "the Bills are implied for 30 points",
                "opponentImpliedTotal", "the Lions are implied for 24.5 points",
                "spread", "the Bills are favored by 5.5 points",
                "gameTotal", "54.5 points"));
        assertThat(line.source()).isEqualTo("nflverse:schedules");
        assertThat(line.publishedAt()).isEqualTo(
                nflverseStore.schedule().map(Schedule::assetUpdatedAt));
    }

    @Test
    void anUnderdogIsCalledOne() {
        feeds.updateIfDue();

        assertThat(facts(evidence("8112", "Garrett Wilson", "WR", "NYJ"),
                "matchup-betting-line-8112"))
                .containsEntry("impliedTeamTotal", "the Jets are implied for 20.5 points")
                .containsEntry("spread", "the Jets are underdogs by 3.5 points");
    }

    @Test
    void aKickersBundleHoldsHisTeamsLine() {
        feeds.updateIfDue();

        List<EvidenceItem> butker = evidence("3678", "Harrison Butker", "K", "KC");

        assertThat(facts(butker, "matchup-betting-line-3678"))
                .containsEntry("impliedTeamTotal", "the Chiefs are implied for 26.25 points");
        assertThat(facts(butker, "unknown-3678")).doesNotContainKey("bettingLine");
    }

    @Test
    void matchupEvidenceHoldsTheLineToo() {
        feeds.updateIfDue();

        assertThat(matchups.forWeek(OptionalInt.of(2), clock.instant())
                .about("8138", "James Cook", "RB", "BUF"))
                .extracting(EvidenceItem::id).contains("matchup-betting-line-8138");
    }

    @Test
    void aGameWithNoLineIsUnknown() {
        feeds.updateIfDue();

        assertThat(facts(evidence("6794", "Justin Jefferson", "WR", "MIN"), "unknown-6794"))
                .containsEntry("bettingLine",
                        "unknown: no betting line is posted for his team's game");
    }

    @Test
    void onceAGameStartsItsLineIsHistory() {
        feeds.updateIfDue();
        clock.set(AFTER_THE_THURSDAY_KICKOFF);

        List<EvidenceItem> cook = evidence("8138", "James Cook", "RB", "BUF");

        assertThat(cook).extracting(EvidenceItem::id).doesNotContain("matchup-betting-line-8138");
        assertThat(facts(cook, "unknown-8138")).containsEntry("bettingLine",
                "unknown: his team's game has started, so its line is history");
    }

    @Test
    void aScheduleWithoutLineColumnsStillLoads() {
        String withoutLines = Fixtures.read(SCHEDULE).replace("spread_line,total_line", "x,y");
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.SCHEDULE_PATH))
                .willReturn(aResponse().withBody(withoutLines)));

        feeds.updateIfDue();

        assertThat(game("2026_02_DET_BUF").impliedTotal("BUF")).isEmpty();
    }

    @Test
    void aScheduleStoredWithoutLinesIsReadThenDownloadedAgain() {
        feeds.updateIfDue();
        ObjectNode stored = OttoJson.MAPPER.valueToTree(nflverseStore.schedule().orElseThrow());
        stored.withObject("/coverage").put("contentVersion", 1);
        for (JsonNode row : stored.path("rows")) {
            ((ObjectNode) row).remove("line");
        }
        store.write("nflverse-schedule", stored);

        assertThat(game("2026_02_DET_BUF").impliedTotal("BUF")).isEmpty();

        clock.advance(Duration.ofHours(2));
        feeds.updateIfDue();

        assertThat(game("2026_02_DET_BUF").impliedTotal("BUF")).hasValue(30);
    }
}
