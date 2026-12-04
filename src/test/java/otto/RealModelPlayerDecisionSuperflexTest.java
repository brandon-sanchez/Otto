package otto;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.format.TelegramHtml;
import otto.harness.MarketStubs;
import otto.harness.OutboundStubs;
import otto.harness.RealModel;
import otto.harness.SleeperStubs;
import otto.harness.StoredRecords;
import otto.harness.WireSeamTest;
import otto.records.DecisionRecord;
import otto.records.DecisionRecords;
import otto.records.ModelExchange;
import otto.records.Outcome;
import otto.records.RunKind;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The two live Superflex Alerts the owner rejected, asked of the real
 * model: Brock Purdy ruled out with two healthy quarterbacks left, and
 * Christian Watson Questionable after a full practice.
 */
@Tag(RealModel.TAG)
class RealModelPlayerDecisionSuperflexTest extends WireSeamTest {

    private static final String USER_ID = "777001";
    private static final String LEAGUE_ID = "1389748403805650944";

    private static final Instant REPORTED = Instant.parse("2026-09-15T16:00:00Z");

    private static final Map<String, Integer> VALUES = Map.of("8183", 6000, "1166", 3000,
            "4881", 4000, "8160", 5000);
    private static final Map<String, String> POSITIONS = Map.of("8183", "QB", "1166", "QB",
            "4881", "QB", "8160", "WR");

    /** The longest Questionable advice the check lets through, in characters. */
    private static final int SHORT = 280;

    private static final String REHEARSAL_PURDY = """
            {
              "message": "Start Baker Mayfield at QB, move Brock Purdy to IR and add Rashid \
            Shaheed.",
              "plan": "ir-add",
              "move": {"start": "4881", "bench": "8183", "slot": "QB"},
              "players": ["8183", "4881", "9100"],
              "claims": [],
              "comparisons": [],
              "conditions": []
            }
            """;

    private static final String REHEARSAL_WATSON = """
            {
              "message": "Keep Christian Watson in. Keep an eye on his status before kickoff, \
            but he looks likely to play: he was a full participant at his last practice.",
              "plan": "hold",
              "move": null,
              "players": ["8160"],
              "claims": [],
              "comparisons": [],
              "conditions": []
            }
            """;

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private DecisionRecords decisionRecords;

    @Autowired
    private OttoProperties properties;

    @Test
    void aQuarterbackOutWithTwoHealthyQuarterbacksLeftIsNotReplacedWithAnotherQuarterback() {
        baseline();
        statusChange("sleeper/players-nfl-superflex-purdy-out.json", "8183",
                "Brock Purdy - Ruled out for Sunday", REHEARSAL_PURDY);

        String message = adviceSentAsWritten().path("message").asText();
        assertThat(message).doesNotContain("Tommy DeVito", "Treylon Burks");
    }

    @Test
    void aQuestionableMustStartGetsShortNewsLedAdviceAboutHimAlone() {
        baseline();
        statusChange("sleeper/players-nfl-superflex-watson-questionable.json", "8160",
                "Christian Watson - Full participant in Friday's practice", REHEARSAL_WATSON);

        JsonNode answer = adviceSentAsWritten();
        String message = answer.path("message").asText();
        assertThat(answer.path("plan").asText()).isEqualTo("hold");
        assertThat(TelegramHtml.words(message)).hasSizeLessThanOrEqualTo(SHORT);
        assertThat(message).doesNotContain("Treylon Burks", "Rashid Shaheed")
                .containsIgnoringCase("practice");
    }

    private void baseline() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.ROSTERS_PATH,
                "sleeper/rosters-superflex-qbs.json", "rosters-v1");
        SleeperStubs.stubJson(sleeper, SleeperStubs.PLAYERS_PATH,
                "sleeper/players-nfl-superflex.json", "players-v1");
        SleeperStubs.stubJson(sleeper, SleeperStubs.PROJECTIONS_PATH,
                "sleeper/projections-superflex-decisions.json", "projections-v1");
        MarketStubs.fantasyCalcValues(fantasyCalc, false, VALUES, POSITIONS);
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "Baseline.");
        checkRunner.runCheck();
    }

    private void statusChange(String players, String playerId, String headline,
            String rehearsal) {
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
        RealModel.answersAdvice(llm, rehearsal);
        checkRunner.runCheck();
    }

    private JsonNode adviceSentAsWritten() {
        List<DecisionRecord> records = StoredRecords.of(decisionRecords,
                properties.storageDir(), USER_ID, LEAGUE_ID, RunKind.PLAYER_DECISION);
        assertThat(records).hasSize(1);
        DecisionRecord record = records.getFirst();
        ModelExchange last = record.exchanges().getLast();
        assertThat(last.checkFailures())
                .as("check failures on the model's answer %s", last.response())
                .isEmpty();
        assertThat(record.outcome())
                .isEqualTo(new Outcome.Sent(last.response().path("message").asText()));
        return last.response();
    }
}
