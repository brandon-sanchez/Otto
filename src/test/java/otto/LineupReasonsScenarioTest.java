package otto;

import java.io.IOException;
import java.util.List;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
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
import otto.storage.JsonStore;
import otto.storage.OttoJson;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.notContaining;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

class LineupReasonsScenarioTest extends WireSeamTest {

    private static final String SWAP = "⬆️ Start <b>Josh Jacobs</b> over James Cook, +3.5 points";

    private static final String CARRIES_FELL = "Josh Jacobs is the safer start because James "
            + "Cook's share of the carries fell to 33% in week 3 from 73% before that.";

    private static final String MORE_CATCHES = "Dallas Goedert has the better projection, and "
            + "that's all there is to go on.";

    private static final String GOEDERT_SWAP =
            "⬆️ Start <b>Dallas Goedert</b> over Travis Kelce, +2.0 points";

    private static final String DALLAS_GOEDERT = "6813";

    private static final String REASONS_REQUEST = "Explain each start";

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private TelegramWebhook webhook;

    @Autowired
    private DecisionRecords decisionRecords;

    @Autowired
    private OttoProperties properties;

    @Autowired
    private JsonStore store;

    private void cooksCarriesFallAway() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PROJECTIONS_PATH,
                "sleeper/projections-edge.json", "projections-v1");
        NflverseStubs.jamesCooksRoleSlips(nflverse);
    }

    private void goedertAlsoProjectsAboveKelce() throws IOException {
        ObjectNode projections = (ObjectNode) OttoJson.MAPPER.readTree(getClass()
                .getResourceAsStream("/fixtures/sleeper/projections-edge.json"));
        projections.putObject(DALLAS_GOEDERT).put("rec", 6).put("rec_yd", 40);
        sleeper.stubFor(get(urlEqualTo(SleeperStubs.PROJECTIONS_PATH))
                .willReturn(okJson(projections.toString())));
    }

    private void askForTheLineup(String... replies) {
        askForTheLineup(() -> { }, replies);
    }

    private void askForTheLineup(Runnable afterTheFeedsRan, String... replies) {
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        checkRunner.runCheck();
        feeds.updateIfDue();
        afterTheFeedsRan.run();
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmCallsToolThenPhrases(llm, "recommend_lineup", "{}", "Unchecked words.");
        if (replies.length > 0) {
            OutboundStubs.llmAdvises(llm, replies);
        }
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("lineup")))
                .isEqualTo(WebhookResult.OK);
    }

    private static String reasons(String message) {
        return """
                {"message": %s, "move": null, "players": [], "claims": []}
                """.formatted(OutboundStubs.jsonString(message));
    }

    private static void theUserReads(String... texts) {
        var sent = postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(notContaining("Unchecked words."));
        for (String text : texts) {
            sent = sent.withRequestBody(containing(text));
        }
        telegram.verify(1, sent);
    }

    private List<DecisionRecord> records() {
        return StoredRecords.of(decisionRecords, properties.storageDir(), "777001",
                "1389748403805650944", RunKind.LINEUP_REASONS);
    }

    @Test
    void aSwapIsExplainedByTheFallingCarriesThatDecideItAndNotByTheProjection() {
        cooksCarriesFallAway();

        askForTheLineup(reasons(CARRIES_FELL));

        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing(REASONS_REQUEST))
                .withRequestBody(containing("33% in week 3, down from 73% in weeks 1 to 2")));
        theUserReads(SWAP, "\\n\\n" + CARRIES_FELL, "Projected <b>145.0 → 148.5</b>");
        assertThat(records()).singleElement().satisfies(record ->
                assertThat(record.outcome()).isEqualTo(new Outcome.Sent(CARRIES_FELL)));
    }

    @Test
    void reasonsFollowTheLineupInTheOrderOfTheSwaps() throws IOException {
        cooksCarriesFallAway();
        goedertAlsoProjectsAboveKelce();

        askForTheLineup(reasons(MORE_CATCHES + "\n" + CARRIES_FELL),
                reasons(CARRIES_FELL + "\n" + MORE_CATCHES));

        theUserReads(SWAP + "\\n" + GOEDERT_SWAP,
                "\\n\\n" + CARRIES_FELL + "\\n\\n" + MORE_CATCHES);
    }

    @Test
    void aReasonThatWouldShowOnTwoLinesIsSentBack() throws IOException {
        cooksCarriesFallAway();
        goedertAlsoProjectsAboveKelce();

        askForTheLineup(reasons("Josh Jacobs is the safer start.<br>James Cook is losing "
                        + "carries.\n" + MORE_CATCHES),
                reasons(CARRIES_FELL + "\n" + MORE_CATCHES));

        theUserReads(SWAP + "\\n" + GOEDERT_SWAP,
                "\\n\\n" + CARRIES_FELL + "\\n\\n" + MORE_CATCHES);
    }

    @Test
    void aReasonWithANumberTheEvidenceLacksIsSentBackAndThenLeftOut() {
        cooksCarriesFallAway();

        askForTheLineup(reasons("Josh Jacobs has 88% of the carries."));

        llm.verify(2, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing(REASONS_REQUEST)));
        theUserReads(SWAP, "Projected <b>145.0 → 148.5</b>");
        telegram.verify(0, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing("88%")));
        assertThat(records()).singleElement().satisfies(record ->
                assertThat(record.outcome()).isInstanceOf(Outcome.Withheld.class));
    }

    @Test
    void reasonsInTheWrongOrderAreSentBackEvenWhenEachNamesBothStarters() throws IOException {
        cooksCarriesFallAway();
        goedertAlsoProjectsAboveKelce();

        askForTheLineup(reasons("Unlike Josh Jacobs, Dallas Goedert only has the projection.\n"
                        + "Unlike Dallas Goedert, Josh Jacobs is gaining on James Cook."),
                reasons(CARRIES_FELL + "\n" + MORE_CATCHES));

        theUserReads(SWAP + "\\n" + GOEDERT_SWAP,
                "\\n\\n" + CARRIES_FELL + "\\n\\n" + MORE_CATCHES);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Josh Jacobs should sit this week, so start James Cook instead.",
        "James Cook gets more work than Josh Jacobs, so I'd be starting Cook.",
        "⬆️ Start <b>James Cook</b> over Josh Jacobs, +3.5 points",
        "Sit Josh Jacobs this week.",
        "Don't start Josh Jacobs this week.",
        "I'd bench Josh Jacobs for James Cook.",
        "Josh Jacobs is fine, but play James Cook over him.",
        "Josh Jacobs is fine, but James Cook should start.",
        "Josh Jacobs loses out, so start RB James Cook."})
    void aReasonThatTellsTheUserToStartTheOtherPlayerIsLeftOut(String reversed) {
        cooksCarriesFallAway();

        askForTheLineup(reasons(reversed));

        theUserReads(SWAP + "\\nProjected <b>145.0 → 148.5</b>");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "James Cook Jr. | Josh Jacobs should sit, so start James Cook Jr. instead.",
        "James Cook III | Josh Jacobs is behind James Cook III, so start Cook instead.",
        "Amon-Ra St. Brown | Josh Jacobs is behind Amon-Ra St. Brown, so start St. Brown."})
    void aNameWithASuffixOrTwoWordSurnameIsStillCaughtInAReversedReason(String sits,
            String reversed) throws IOException {
        cooksCarriesFallAway();
        ObjectNode players = (ObjectNode) OttoJson.MAPPER.readTree(getClass()
                .getResourceAsStream("/fixtures/sleeper/players-nfl.json"));
        ((ObjectNode) players.get("8138")).put("full_name", sits);
        sleeper.stubFor(get(urlEqualTo(SleeperStubs.PLAYERS_PATH))
                .willReturn(okJson(players.toString())));

        askForTheLineup(reasons(reversed));

        theUserReads(SWAP.replace("James Cook", sits)
                + "\\nProjected <b>145.0 → 148.5</b>");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Josh Jacobs is the safer start, so don't start James Cook.",
        "Josh Jacobs is safer, though the best reason to start James Cook is his bigger share "
                + "of the carries before week 3."})
    void aReasonThatAgreesWithTheSwapIsKept(String agrees) {
        cooksCarriesFallAway();

        askForTheLineup(reasons(agrees));

        theUserReads(SWAP, "\\n\\n" + agrees);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Dallas Goedert has the better projection, so also start Cook over Jacobs.",
        "Dallas Goedert has the better projection, unlike Jacobs."})
    void aReasonThatNamesAnotherSwapsPlayerBySurnameIsLeftOut(String second) throws IOException {
        cooksCarriesFallAway();
        goedertAlsoProjectsAboveKelce();

        askForTheLineup(reasons(CARRIES_FELL + "\n" + second));

        theUserReads(SWAP + "\\n" + GOEDERT_SWAP);
    }

    @Test
    void aNumberBesideTheWrongPlayerIsLeftOut() {
        cooksCarriesFallAway();

        askForTheLineup(reasons("James Cook is steady, while Josh Jacobs' share of the carries "
                + "fell to 33% in week 3 from 73% before that."));

        theUserReads(SWAP + "\\nProjected <b>145.0 → 148.5</b>");
    }

    @Test
    void formattingAroundTwoReasonsStaysOnTheFirst() throws IOException {
        cooksCarriesFallAway();
        goedertAlsoProjectsAboveKelce();

        askForTheLineup(reasons("<b>" + CARRIES_FELL + "\n" + MORE_CATCHES + "</b>"));

        theUserReads(SWAP + "\\n" + GOEDERT_SWAP,
                "\\n\\n<b>" + CARRIES_FELL + "</b>\\n\\n" + MORE_CATCHES);
    }

    @Test
    void whenTheStoredStatsCannotBeReadTheLineupGoesOutWithoutReasons() {
        cooksCarriesFallAway();

        askForTheLineup(() -> store.write("nflverse-weekly-stats", "not a stats document"),
                reasons(CARRIES_FELL));

        theUserReads(SWAP + "\\nProjected <b>145.0 → 148.5</b>");
        OutboundStubs.llmWroteNoAdvice(llm);
    }

    @Test
    void aReplyThatSkipsTheNamedStarterIsSentBackForOneLineACall() {
        cooksCarriesFallAway();

        askForTheLineup(reasons("James Cook is losing carries."), reasons(CARRIES_FELL));

        theUserReads(SWAP, "\\n\\n" + CARRIES_FELL);
    }

    @Test
    void withTheWeeklyStatsDownTheLineupStillGoesOutAndTheTrendIsUnknown() {
        cooksCarriesFallAway();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_RELEASE_PATH))
                .willReturn(aResponse().withStatus(503)));
        String projectionOnly = "Josh Jacobs has the better projection, and I can't see how "
                + "either role is trending.";

        askForTheLineup(reasons(projectionOnly));

        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing(REASONS_REQUEST))
                .withRequestBody(containing("\\\"usageTrend\\\":\\\"unknown: "))
                .withRequestBody(notContaining("carryShare")));
        theUserReads(SWAP, "\\n\\n" + projectionOnly);
    }
}
