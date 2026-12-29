package otto.replay;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;

import otto.advice.RecordedForms;
import otto.directory.PlayerDirectoryService;
import otto.harness.RealModel;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The replay command: asks a real model for saved answers again and
 * writes them side by side at {@link #SHEET}. It costs money, so it
 * runs only with the real-model suite and only when given cases.
 * {@code docs/improving-prompts.md} says how to run it.
 *
 * <p>Reads three system properties:
 * <ul>
 *   <li>{@value #CASES} - a saved answer, or a folder of them. Required.</li>
 *   <li>{@value #MODELS} - the settings to compare, as
 *       {@code model:level} with commas between them. Defaults to the
 *       one production uses.</li>
 *   <li>{@value #MAX_CALLS} - the most model calls to pay for, 20 unless
 *       set.</li>
 * </ul>
 */
@Tag(RealModel.TAG)
@EnabledIfSystemProperty(named = RealModelReplayTest.CASES, matches = ".+")
class RealModelReplayTest extends WireSeamTest {

    static final String CASES = "otto.replay.cases";
    private static final String MODELS = "otto.replay.models";
    private static final String MAX_CALLS = "otto.replay.max-calls";

    private static final String PRODUCTION = "gpt-5.6-luna:none";
    private static final Path SHEET = Path.of("target", "prompt-replay.html");

    @Autowired
    private ChatClient.Builder chat;

    @Autowired
    private List<RecordedForms> writers;

    @Autowired
    private PlayerDirectoryService players;

    @Test
    void savedAnswersAreAskedForAgain() throws IOException {
        ReplayCase.Found found = ReplayCase.in(Path.of(System.getProperty(CASES)), writers);
        List<PromptReplay.Setting> settings =
                PromptReplay.Setting.parse(System.getProperty(MODELS, PRODUCTION));
        assertThat(found.cases()).as("saved answers to ask for again").isNotEmpty();
        assertThat(PromptReplay.calls(found.cases(), settings))
                .as("model calls this would pay for; raise the limit with -D%s", MAX_CALLS)
                .isLessThanOrEqualTo(Integer.getInteger(MAX_CALLS, 20));
        knowTodaysPlayers();
        RealModel.answersEverything(llm, "{\"message\": \"A rehearsed answer.\"}");

        String sheet = ReplaySheet.of(PromptReplay.run(chat.build(), found.cases(), settings),
                found.leftOut());

        Files.createDirectories(SHEET.getParent());
        Files.writeString(SHEET, sheet);
    }

    /** Turned off here: a saved prompt may open with an older persona. */
    @Override
    protected void everySystemMessageOpensWithTheSharedPersona() {
    }

    /** The checks catch a player the evidence never named only when they know his name. */
    private void knowTodaysPlayers() {
        sleeper.stubFor(get(urlPathEqualTo(SleeperStubs.PLAYERS_PATH))
                .willReturn(aResponse().proxiedFrom("https://api.sleeper.app")));
        assertThat(players.refreshNow())
                .isNotInstanceOf(PlayerDirectoryService.Update.Unavailable.class);
    }
}
