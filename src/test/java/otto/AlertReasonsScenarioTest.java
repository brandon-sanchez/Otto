package otto;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import otto.alerts.MuteStore;
import otto.check.CheckRunner;
import otto.harness.AdviceStubs;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.StoredRecords;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.records.DecisionRecord;
import otto.records.DecisionRecords;
import otto.records.Outcome;
import otto.records.RunKind;
import otto.settings.Trigger;
import otto.storage.JsonStore;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

class AlertReasonsScenarioTest extends WireSeamTest {

    private static final String COOKS_CARRIES = "33% in week 3, down from 73% in weeks 1 to 2";

    private static final String JACOBS_FOR_COOK = "Start Josh Jacobs over James Cook at RB. "
            + "James Cook's share of the carries fell to 33% in week 3 from 73% before that.";

    private static final String KEEP_COOK_ON_THE_BENCH = "Keep James Cook, but start Josh Jacobs "
            + "over him at FLEX this week. James Cook's share of the carries fell to 33% in week "
            + "3 from 73% before that.";

    private static final String ROLE_SLIP_REQUEST = "whose role may have slipped";

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private MuteStore muteStore;

    @Autowired
    private JsonStore store;

    @Autowired
    private DecisionRecords decisionRecords;

    @Autowired
    private OttoProperties properties;

    private void cooksCarriesFallAway(String projections) {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PROJECTIONS_PATH, projections,
                "projections-v1");
        SleeperStubs.noNewsByDefault(sleeper);
        NflverseStubs.jamesCooksRoleSlips(nflverse);
        feeds.updateIfDue();
        OutboundStubs.telegramOk(telegram);
    }

    private void onlyTheLineupProblemIsWorthAnAlert() {
        muteStore.mute("class:role-slip", clock.instant());
        cooksCarriesFallAway("sleeper/projections-edge.json");
    }

    private static String startJacobs(String message) {
        return """
                {"message": %s,
                 "move": {"start": "5850", "bench": "8138", "slot": "RB"},
                 "players": ["5850", "8138"],
                 "claims": [{"text": "James Cook's share of the carries fell to 33%% in week 3",
                             "evidence": ["usage-trend-8138"]}],
                 "comparisons": []}
                """.formatted(OutboundStubs.jsonString(message));
    }

    private void anIllegalLineup() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.ROSTERS_PATH, "sleeper/rosters-illegal.json",
                "rosters-v1");
        SleeperStubs.stubJson(sleeper, SleeperStubs.PLAYERS_PATH,
                "sleeper/players-nfl-mccaffrey-out.json", "players-v1");
        NflverseStubs.jamesCooksRoleSlips(nflverse);
        feeds.updateIfDue();
        OutboundStubs.telegramOk(telegram);
    }

    private static void modelAskedForAdvice(int times) {
        llm.verify(times, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH)));
    }

    private static void theUserReads(String advice) {
        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(matchingJsonPath("$.text", OutboundStubs.underHeadline(advice))));
    }

    private List<DecisionRecord> alertRecords() {
        return StoredRecords.of(decisionRecords, properties.storageDir(), "777001",
                "1389748403805650944", RunKind.ALERT);
    }

    @Test
    void aBenchSwapIsExplainedByTheFallingCarriesThatDecideIt() {
        onlyTheLineupProblemIsWorthAnAlert();
        OutboundStubs.llmAdvises(llm, startJacobs(JACOBS_FOR_COOK));

        checkRunner.runCheck();

        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing(COOKS_CARRIES)));
        theUserReads(JACOBS_FOR_COOK);
    }

    @Test
    void aPlayerDecisionIsExplainedByTheFallingCarriesThatDecideIt() {
        cooksCarriesFallAway("sleeper/projections-decisions.json");
        muteStore.mute(Trigger.WAIVER.muteTarget(), clock.instant());
        SleeperStubs.stubJson(sleeper, SleeperStubs.PLAYERS_PATH,
                "sleeper/players-nfl-decisions.json", "players-v1");
        OutboundStubs.llmPhrases(llm, "A lineup alert.");
        OutboundStubs.llmAdvisesOn(llm, ROLE_SLIP_REQUEST,
                AdviceStubs.decision(KEEP_COOK_ON_THE_BENCH, "hold",
                        "{\"start\": \"5850\", \"bench\": \"8138\", \"slot\": \"FLEX\"}",
                        List.of("8138", "5850"), List.of()));

        checkRunner.runCheck();

        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing(ROLE_SLIP_REQUEST))
                .withRequestBody(containing(COOKS_CARRIES)));
        theUserReads(KEEP_COOK_ON_THE_BENCH);
    }

    @Test
    void theSameStatsReadAgainNeverAskTheModelAboutAWithheldAlertAgain() {
        onlyTheLineupProblemIsWorthAnAlert();
        String wrongNumber = startJacobs(JACOBS_FOR_COOK.replace("33%", "88%"));
        OutboundStubs.llmAdvises(llm, wrongNumber);
        checkRunner.runCheck();
        modelAskedForAdvice(2);

        clock.advance(Duration.ofMinutes(1));
        checkRunner.runCheck();
        NflverseStubs.weeklyStatsRepublished(nflverse);
        clock.advance(Duration.ofHours(1));
        feeds.updateIfDue();
        checkRunner.runCheck();

        modelAskedForAdvice(2);
        assertThat(alertRecords()).singleElement().satisfies(record ->
                assertThat(record.outcome()).isInstanceOf(Outcome.Withheld.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"nflverse-weekly-stats", "nflverse-players", "nflverse-schedule",
        "nflverse-player-ids"})
    void whenTheStoredFactsCannotBeReadAnUrgentAlertStillGoesOut(String document) {
        anIllegalLineup();
        store.write(document, "not the document Otto stored");
        OutboundStubs.llmRefuses(llm);

        checkRunner.runCheck();

        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing("Christian McCaffrey")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"nflverse-weekly-stats", "nflverse-players", "nflverse-player-ids"})
    void whenTheStoredFactsCannotBeReadAStatusChangeStillGoesOut(String document) {
        cooksCarriesFallAway("sleeper/projections-decisions.json");
        SleeperStubs.stubJson(sleeper, SleeperStubs.PLAYERS_PATH,
                "sleeper/players-nfl-decisions.json", "players-v1");
        OutboundStubs.llmPhrases(llm, "Baseline.");
        checkRunner.runCheck();
        telegram.resetRequests();
        store.write(document, "not the document Otto stored");
        OutboundStubs.llmRefuses(llm);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PLAYERS_PATH,
                "sleeper/players-nfl-decisions-mccaffrey-out.json", "players-v2");

        clock.advance(Duration.ofMinutes(1));
        checkRunner.runCheck();

        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing("Christian McCaffrey")));
    }

    @Test
    void whenTheStoredFactsCannotBeReadTheModelStillAdvisesFromWhatItHas() {
        onlyTheLineupProblemIsWorthAnAlert();
        store.write("nflverse-weekly-stats", "not a stats document");
        AdviceStubs.llmRecommends(llm, AdviceStubs.JACOBS_OVER_COOK);

        checkRunner.runCheck();

        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("unknown: Otto can't read the stats it has stored")));
        theUserReads(AdviceStubs.message(AdviceStubs.JACOBS_OVER_COOK));
    }
}
