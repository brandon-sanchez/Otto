package otto.advice;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import otto.directory.DirectoryPlayer;
import otto.directory.PlayerDirectory;
import otto.directory.PlayerDirectoryStore;
import otto.directory.PlayerHealth;
import otto.storage.DocumentBackend;
import otto.storage.JsonStore;

import static org.assertj.core.api.Assertions.assertThat;

class AdviceCheckDecisionTest {

    private static final Instant NOW = Instant.parse("2026-11-17T12:00:00Z");

    private static final DocumentBackend NOTHING_STORED = new DocumentBackend() {
        @Override
        public Optional<byte[]> load(String name) {
            return Optional.empty();
        }

        @Override
        public void store(String name, byte[] json) {
        }

        @Override
        public void delete(String name) {
        }
    };

    private final AdviceCheck check = new AdviceCheck(
            new PlayerDirectoryStore(new JsonStore(NOTHING_STORED)) {
                @Override
                public Optional<PlayerDirectory> read() {
                    return Optional.of(new PlayerDirectory("etag", NOW, Map.of(
                            "1", wideReceiver("1", "Christian Watson"),
                            "2", wideReceiver("2", "Treylon Burks"),
                            "3", wideReceiver("3", "Rashid Shaheed")), Map.of(), Map.of()));
                }
            });

    private static final EvidenceBundle WATSON_QUESTIONABLE = new EvidenceBundle(
            "Advise what to do with Christian Watson after his status change.",
            List.of(new EvidenceItem("news-1", "test", Optional.empty(), NOW, "latest report",
                    Map.of("latestReport", "Watson was a full participant in practice."))),
            List.of(new BundlePlayer("1", "Christian Watson", Optional.empty()),
                    new BundlePlayer("2", "Treylon Burks", Optional.empty()),
                    new BundlePlayer("3", "Rashid Shaheed", Optional.empty())),
            List.of(new LineupMove("2", "1", "WR")), true, Optional.empty(), 600,
            Optional.empty(),
            List.of(new RosterPlan("hold", "Keep Christian Watson where he is.", Optional.empty(),
                            Optional.empty()),
                    new RosterPlan("hold-add", "Keep Christian Watson and add Rashid Shaheed.",
                            Optional.empty(), Optional.of("3"))),
            List.of());

    private static DirectoryPlayer wideReceiver(String id, String name) {
        return new DirectoryPlayer(id, name, "WR", "GB", PlayerHealth.ACTIVE, Optional.empty());
    }

    private List<String> failures(String message, String plan, String move) {
        return check.check(WATSON_QUESTIONABLE, """
                {"message": "%s", "move": %s, "players": [], "claims": [], "comparisons": [],
                 "plan": "%s", "conditions": []}""".formatted(message, move, plan)).messages();
    }

    @Test
    void anAnswerMayNameOnlyThePlayerAndThoseItsPlanOrMoveInvolves() {
        assertThat(failures("Keep Christian Watson in. He practiced fully, unlike Treylon "
                + "Burks.", "hold", "null")).anySatisfy(failure -> assertThat(failure)
                        .contains("names Treylon Burks", "recommends no lineup move or roster "
                                + "plan that involves him"));
        assertThat(failures("Keep Christian Watson and add Rashid Shaheed.", "hold-add", "null"))
                .isEmpty();
        assertThat(failures("Start Treylon Burks over Christian Watson.", "hold",
                "{\"start\": \"2\", \"bench\": \"1\", \"slot\": \"WR\"}")).isEmpty();
    }

    @Test
    void anAnswerSaysItsPlanInWordsNeverByItsId() {
        assertThat(failures("<b>hold-add</b> Keep Christian Watson and add Rashid Shaheed.",
                "hold-add", "null")).anySatisfy(failure -> assertThat(failure)
                        .contains("\"hold-add\"", "plain words"));
    }

    @Test
    void eachFailureNamesTheRuleItBreaks() {
        assertThat(check.check(WATSON_QUESTIONABLE, """
                {"message": "Christian Watson is a lock for 91 points.", "move": null,
                 "players": ["1"], "claims": [], "comparisons": [], "plan": "drop",
                 "conditions": []}""").failures())
                .extracting(failure -> failure.rule().code())
                .containsExactlyInAnyOrder("numbers", "plan", "voice");
        assertThat(check.check(WATSON_QUESTIONABLE, "Keep Christian Watson.").failures())
                .extracting(CheckFailure::rule)
                .containsExactly(AdviceRule.READABLE);
    }
}
