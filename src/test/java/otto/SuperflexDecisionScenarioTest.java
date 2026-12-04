package otto;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.harness.MarketStubs;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.StoredRecords;
import otto.harness.WireSeamTest;
import otto.records.DecisionRecord;
import otto.records.DecisionRecords;
import otto.records.Outcome;
import otto.records.RunKind;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Status-change decisions in a 12-team redraft Superflex league whose
 * user starts Brock Purdy at QB and Kirk Cousins at Superflex, with Baker
 * Mayfield on the bench: the live league whose Alerts suggested adding a
 * fourth quarterback and named a bench receiver nobody asked about.
 */
class SuperflexDecisionScenarioTest extends WireSeamTest {

    private static final String USER_ID = "777001";
    private static final String LEAGUE_ID = "1389748403805650944";

    private static final String PURDY = "8183";
    private static final String COUSINS = "1166";
    private static final String MAYFIELD = "4881";
    private static final String DEVITO = "9221";
    private static final String SHAHEED = "9100";
    private static final String WATSON = "8160";

    private static final String PURDY_IR_ADD = "Start Baker Mayfield at QB, move Brock Purdy "
            + "to IR and add Rashid Shaheed.";

    private static final String WATSON_HOLD = "Keep Christian Watson in. Keep an eye on his "
            + "status before kickoff, but he looks likely to play: he was a full participant "
            + "at his last practice.";

    private static final Instant REPORTED = Instant.parse("2026-09-15T16:00:00Z");

    /** The redraft market list, with Purdy and Watson among the league's starters. */
    private static final Map<String, Integer> VALUES = Map.of(PURDY, 6000, COUSINS, 3000,
            MAYFIELD, 4000, WATSON, 5000);
    private static final Map<String, String> POSITIONS = Map.of(PURDY, "QB", COUSINS, "QB",
            MAYFIELD, "QB", WATSON, "WR");

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private DecisionRecords decisionRecords;

    @Autowired
    private OttoProperties properties;

    private void baseline(String players) {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.LEAGUE_PATH, "sleeper/league-in-season.json",
                "league-v1");
        SleeperStubs.stubJson(sleeper, SleeperStubs.ROSTERS_PATH,
                "sleeper/rosters-superflex-qbs.json", "rosters-v1");
        SleeperStubs.stubJson(sleeper, SleeperStubs.PLAYERS_PATH, players, "players-v1");
        SleeperStubs.stubJson(sleeper, SleeperStubs.PROJECTIONS_PATH,
                "sleeper/projections-superflex-decisions.json", "projections-v1");
        MarketStubs.fantasyCalcValues(fantasyCalc, false, VALUES, POSITIONS);
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "Baseline.");
        checkRunner.runCheck();
    }

    private void statusChange(String players, String playerId, String headline,
            String... answers) {
        clock.advance(Duration.ofSeconds(61));
        sleeper.resetAll();
        SleeperStubs.allNotModified(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PLAYERS_PATH, players, "players-v2");
        SleeperStubs.noNewsByDefault(sleeper);
        sleeper.stubFor(get(urlPathEqualTo("/players/nfl/%s/news".formatted(playerId)))
                .willReturn(okJson("""
                        [{"metadata": {"title": "%s", "description": null, "analysis": null},
                          "source": "rotowire", "sport": "nfl", "source_key": "5501",
                          "published": %d}]
                        """.formatted(headline, REPORTED.toEpochMilli()))));
        OutboundStubs.llmAdvises(llm, answers);
        checkRunner.runCheck();
    }

    private static String purdyAnswer(String message, String plan, String players) {
        return """
                {
                  "message": "%s",
                  "plan": "%s",
                  "move": {"start": "4881", "bench": "8183", "slot": "QB"},
                  "players": [%s],
                  "claims": [],
                  "comparisons": [],
                  "conditions": []
                }
                """.formatted(message, plan, players);
    }

    @Test
    void aQuarterbackOutWithTwoHealthyQuarterbacksLeftGetsAPickupAtAnotherPosition() {
        baseline("sleeper/players-nfl-superflex.json");
        statusChange("sleeper/players-nfl-superflex-purdy-out.json", PURDY,
                "Brock Purdy - Ruled out for Sunday", purdyAnswer("Start Baker Mayfield at QB, "
                        + "move Brock Purdy to IR and add Rashid Shaheed.", "ir-add",
                        "\"8183\", \"4881\", \"9100\""));

        DecisionRecord record = onlyDecision();
        String plans = record.comparisons().path("rosterPlans").toString();
        assertThat(plans).contains(plan("ir-add"), "\"add\":\"" + SHAHEED + "\"")
                .doesNotContain(DEVITO, plan("ir"), plan("drop"));
        String request = record.exchanges().getFirst().request().toString();
        assertThat(record.candidates()).anySatisfy(candidate -> assertThat(candidate.reason())
                .isEqualTo("the free agent who beats your weakest WR by the most this week"));
        assertThat(request).doesNotContain("Tommy DeVito")
                .contains("he is the 1st QB on the FantasyCalc redraft market value list, a "
                        + "must-start in this league");
    }

    @Test
    void aQuarterbackOutWhileTheOtherStarterIsQuestionableGetsAQuarterbackPickup() {
        baseline("sleeper/players-nfl-superflex-cousins-questionable.json");
        statusChange("sleeper/players-nfl-superflex-purdy-out-cousins-questionable.json", PURDY,
                "Brock Purdy - Ruled out for Sunday", purdyAnswer("Start Baker Mayfield at QB, "
                        + "move Brock Purdy to IR and add Tommy DeVito.", "ir-add",
                        "\"8183\", \"4881\", \"9221\""));

        assertThat(onlyDecision().comparisons().path("rosterPlans").toString())
                .contains(plan("ir-add"), "\"add\":\"" + DEVITO + "\"");
    }

    @Test
    void aQuarterbackOutForWeeksGetsAQuarterbackPickupEvenWithHealthyBackups() {
        baseline("sleeper/players-nfl-superflex.json");
        statusChange("sleeper/players-nfl-superflex-purdy-out.json", PURDY,
                "Brock Purdy - Expected to miss four to six weeks", purdyAnswer("Start Baker "
                        + "Mayfield at QB, move Brock Purdy to IR and add Tommy DeVito.",
                        "ir-add", "\"8183\", \"4881\", \"9221\""));

        assertThat(onlyDecision().comparisons().path("rosterPlans").toString())
                .contains(plan("ir-add"), "\"add\":\"" + DEVITO + "\"");
    }

    @Test
    void aPlayerTheAdviceDoesNotMoveIsNeverNamed() {
        baseline("sleeper/players-nfl-superflex.json");
        String aside = purdyAnswer("Start Baker Mayfield at QB and keep Brock Purdy for now. "
                + "Rashid Shaheed is there if you want depth.", "hold", "\"8183\", \"4881\", "
                + "\"9100\"");
        String focused = purdyAnswer(PURDY_IR_ADD, "ir-add", "\"8183\", \"4881\", \"9100\"");
        statusChange("sleeper/players-nfl-superflex-purdy-out.json", PURDY,
                "Brock Purdy - Ruled out for Sunday", aside, focused);

        DecisionRecord record = onlyDecision();
        assertThat(record.exchanges().getFirst().checkFailures()).anySatisfy(failure ->
                assertThat(failure).contains("Rashid Shaheed", "recommends no lineup move or "
                        + "roster plan that involves him"));
        assertThat(record.outcome()).isEqualTo(new Outcome.Sent(PURDY_IR_ADD));
        assertThat(record.exchanges().getFirst().request().toString()).contains(
                "recommends a lineup move or roster plan that involves him, and never compare");
    }

    @Test
    void aQuestionableMustStartGetsShortNewsLedAdvice() {
        baseline("sleeper/players-nfl-superflex.json");
        String rambling = watsonHold("Keep Christian Watson in your WR slot. He has been a "
                + "steady part of the passing game all season, so there is no reason to bench "
                + "him now. He was a full participant at his last practice, which is a good sign "
                + "for Sunday. Keep an eye on his status before kickoff, though, in case "
                + "anything changes late in the week before the game.");
        statusChange("sleeper/players-nfl-superflex-watson-questionable.json", WATSON,
                "Christian Watson - Full participant in Friday's practice", rambling,
                watsonHold(WATSON_HOLD));

        DecisionRecord record = onlyDecision();
        assertThat(record.outcome()).isEqualTo(new Outcome.Sent(WATSON_HOLD));
        assertThat(record.exchanges().getFirst().request().toString())
                .contains("maxLength\\\":280",
                        "lead with what his latest report says about his chance to play");
        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(matchingJsonPath("$.text",
                        OutboundStubs.underHeadline(WATSON_HOLD))));
    }

    private static String watsonHold(String message) {
        return """
                {
                  "message": "%s",
                  "plan": "hold",
                  "move": null,
                  "players": ["8160"],
                  "claims": [],
                  "comparisons": [],
                  "conditions": []
                }
                """.formatted(message);
    }

    @Test
    void aQuestionableMustStartReceiverIsNeverOfferedAsADropOrComparedWithABenchReceiver() {
        baseline("sleeper/players-nfl-superflex.json");
        statusChange("sleeper/players-nfl-superflex-watson-questionable.json", WATSON,
                "Christian Watson - Full participant in Friday's practice", """
                        {
                          "message": "Keep Christian Watson in. Keep an eye on his status before \
                        kickoff, but he looks likely to play: he was a full participant at his last \
                        practice.",
                          "plan": "hold",
                          "move": null,
                          "players": ["8160"],
                          "claims": [],
                          "comparisons": [],
                          "conditions": []
                        }
                        """);

        DecisionRecord record = onlyDecision();
        assertThat(record.comparisons().path("rosterPlans").toString())
                .contains(plan("hold")).doesNotContain(plan("drop"), plan("hold-add"));
        assertThat(record.exchanges().getFirst().request().toString())
                .contains("he is the 1st WR on the FantasyCalc redraft market value list")
                .doesNotContain("Treylon Burks", "Rashid Shaheed");
    }

    private static String plan(String id) {
        return "\"id\":\"" + id + "\"";
    }

    private DecisionRecord onlyDecision() {
        List<DecisionRecord> records = StoredRecords.of(decisionRecords,
                properties.storageDir(), USER_ID, LEAGUE_ID, RunKind.PLAYER_DECISION);
        assertThat(records).hasSize(1);
        return records.getFirst();
    }
}
