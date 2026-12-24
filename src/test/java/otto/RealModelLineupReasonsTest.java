package otto;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

import otto.harness.Fixtures;
import otto.harness.NflverseStubs;
import otto.harness.RealModel.Rehearsal;
import otto.harness.RealModelScenario;
import otto.harness.SleeperStubs;
import otto.nflverse.NflverseFeedService;
import otto.records.DecisionRecord;
import otto.records.ModelExchange;
import otto.records.RunKind;
import otto.storage.OttoJson;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/** Why each lineup swap is worth making, as the real model writes it. */
class RealModelLineupReasonsTest extends RealModelScenario {

    private static final Path RUN = Path.of("target", "lineup-reasons-run.md");
    private static final String JACOBS = "5850";
    private static final String GOEDERT = "6813";
    private static final String JACOBS_REASON = "Josh Jacobs has the better projection.";

    @Autowired
    private NflverseFeedService feeds;

    private void leagueWhere(Runnable nflverseShows) {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PROJECTIONS_PATH,
                "sleeper/projections-edge.json", "projections-v1");
        nflverseShows.run();
    }

    private void askForTheLineup(String scenario, String rehearsed) throws IOException {
        checkRunsQuietly();
        feeds.updateIfDue();
        ask("lineup", new Rehearsal("recommend_lineup", "{}", rehearsed));
        StringBuilder out = new StringBuilder("## " + scenario + "\n\nREPLY:\n");
        replies().forEach(reply -> out.append(reply.split("\n\n-----")[0]).append('\n'));
        for (DecisionRecord record : records(RunKind.LINEUP_REASONS)) {
            evidence(record).forEach((id, facts) -> {
                if (id.startsWith("usage-trend") || id.startsWith("carries")) {
                    out.append("FACT ").append(id).append(' ').append(facts).append('\n');
                }
            });
            for (ModelExchange exchange : record.exchanges()) {
                out.append("\nATTEMPT: ").append(exchange.response())
                        .append("\nFAILURES: ").append(exchange.checkFailures()).append('\n');
            }
            out.append("OUTCOME: ").append(record.outcome()).append("\n\n");
        }
        Files.createDirectories(RUN.getParent());
        Files.writeString(RUN, out, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        assertThat(records(RunKind.LINEUP_REASONS)).hasSize(1);
    }

    @RepeatedTest(4)
    void theStarterWhoSitsIsLosingHisRole() throws IOException {
        leagueWhere(() -> NflverseStubs.jamesCooksRoleSlips(nflverse));
        askForTheLineup("Cook is losing carries", checkedAnswer(JACOBS_REASON, JACOBS));
    }

    @RepeatedTest(4)
    void theStarterWhoSitsHasTheBetterRole() throws IOException {
        leagueWhere(this::jacobsLosesHisCarriesAndCookKeepsHis);
        askForTheLineup("Jacobs is losing carries and Cook keeps his, so the facts favor Cook",
                checkedAnswer(JACOBS_REASON, JACOBS));
    }

    private void jacobsLosesHisCarriesAndCookKeepsHis() {
        NflverseStubs.jamesCookHasAQuietGame(nflverse);
        String row = "00-0099999,B.Backup,Bo Backup,RB,RB,2026,%d,REG,GB,%s,0,0,0,0,0,0,%d,60,0,0,"
                + "1,1,5,0,0,0,0.033,7.5,7.5,NA,NA,NA,NA\n";
        String stats = Fixtures.read("nflverse/stats-player-week-quiet-game.csv")
                .replace("REG,GB,CHI,0,0,0,0,0,0,20,90", "REG,GB,CHI,0,0,0,0,0,0,15,60")
                .replace("REG,GB,WAS,0,0,0,0,0,0,20,90", "REG,GB,WAS,0,0,0,0,0,0,13,45")
                .replace("REG,GB,ATL,0,0,0,0,0,0,20,90", "REG,GB,ATL,0,0,0,0,0,0,4,9")
                .stripTrailing() + "\n" + row.formatted(1, "CHI", 7) + row.formatted(2, "WAS", 9)
                + row.formatted(3, "ATL", 19);
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_2026_PATH)).willReturn(ok(stats)));
    }

    @RepeatedTest(4)
    void twoSwaps() throws IOException {
        leagueWhere(() -> NflverseStubs.jamesCooksRoleSlips(nflverse));
        ObjectNode projections = (ObjectNode) OttoJson.MAPPER.readTree(getClass()
                .getResourceAsStream("/fixtures/sleeper/projections-edge.json"));
        projections.putObject(GOEDERT).put("rec", 6).put("rec_yd", 40);
        sleeper.stubFor(get(urlEqualTo(SleeperStubs.PROJECTIONS_PATH))
                .willReturn(okJson(projections.toString())));
        askForTheLineup("Two swaps", checkedAnswer(JACOBS_REASON
                + "\nDallas Goedert has the better projection.", JACOBS, GOEDERT));
    }
}
