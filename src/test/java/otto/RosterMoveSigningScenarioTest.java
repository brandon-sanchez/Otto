package otto;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.events.Event;
import otto.events.EventLog;
import otto.events.EventType;
import otto.format.Spacing;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.RosterMoveLeague;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;

import static org.assertj.core.api.Assertions.assertThat;

class RosterMoveSigningScenarioTest extends WireSeamTest {

    private static final Instant AFTER_WEEK_16 = Instant.parse("2026-12-29T18:00:00Z");
    private static final int RUNNING_BACK_SLOT = 2;

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private EventLog eventLog;

    private RosterMoveLeague rosteringRodriguez() {
        clock.set(AFTER_WEEK_16);
        NflverseStubs.rosterMovesThrough(nflverse, 16);
        return new RosterMoveLeague(sleeper, 17, AFTER_WEEK_16)
                .userRosters(RosterMoveLeague.RODRIGUEZ);
    }

    private void check(RosterMoveLeague league) {
        league.stub();
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "Another alert.");
        feeds.updateIfDue();
        checkRunner.runCheck();
    }

    private List<Event> moves() {
        return eventLog.all().stream()
                .filter(event -> event.type() == EventType.ALERT_SENT)
                .filter(event -> event.key().startsWith("alert:roster-move:"))
                .toList();
    }

    private String onlyMessage() {
        assertThat(moves()).hasSize(1);
        return moves().getFirst().facts().get("text");
    }

    @Test
    void aSignedPlayerWhoTookTheWorkReplacesTheOneWhoLostIt() {
        check(rosteringRodriguez());

        String why = moves().getFirst().facts().get("why");
        assertThat(onlyMessage()).isEqualTo("""
                ➕ <b>Drop Chris Rodriguez Jr. for J.K. Dobbins.</b>

                The Jaguars signed Dobbins and \
                he's taken over Rodriguez's carries, so I'd make the swap now.

                Dobbins could turn into a starter or flex option later, but I'd keep him on your \
                bench this week.""");
        assertThat(why).isEqualTo("""
                Dobbins has had 12 carries and 1 target a game with the Jaguars. Rodriguez \
                went from 7 carries and 1 target a game to 3 carries and 1 target.

                This week, Dobbins is projected for 9.4 points and Rodriguez for 1.5.""");
        assertThat(Spacing.breathe(onlyMessage())).isEqualTo(onlyMessage());
        assertThat(Spacing.breathe(why)).isEqualTo(why);
    }

    @Test
    void aBetterBenchPlayerTakesTheStartersSlot() {
        check(rosteringRodriguez().lineup(RUNNING_BACK_SLOT, RosterMoveLeague.RODRIGUEZ)
                .projecting("9509", 100));

        assertThat(onlyMessage()).contains("so I'd make the swap now.\n\nDobbins could turn into "
                + "a starter or flex option later, but this week I'd start Josh Jacobs in "
                + "Rodriguez's spot.");
    }

    @Test
    void aDynastyManagerIsNotToldToDropHim() {
        check(rosteringRodriguez().dynasty());

        assertThat(onlyMessage()).startsWith("➕ <b>Pick up J.K. Dobbins.</b>\n\nThe Jaguars signed "
                + "Dobbins and he's taken over Rodriguez's carries, so I'd use your open roster "
                + "spot on him.");
    }

    @Test
    void aSigningSendsNothingWhenARivalHasHim() {
        check(rosteringRodriguez().rivalRosters(RosterMoveLeague.DOBBINS));

        assertThat(moves()).isEmpty();
    }

    @Test
    void aSigningSendsNothingWhenTheNewPlayerIsNoBetterThisWeek() {
        check(rosteringRodriguez().projecting(RosterMoveLeague.RODRIGUEZ, 90));

        assertThat(moves()).isEmpty();
    }

    @Test
    void aSigningSendsNothingInTheLastWeekUnlessHeStarts() {
        check(rosteringRodriguez().endingInWeek17());

        assertThat(moves()).isEmpty();
    }

    @Test
    void aPlayerWhoIsOnlyHurtIsNotDropped() {
        check(rosteringRodriguez().injured(RosterMoveLeague.RODRIGUEZ, "Out"));

        assertThat(moves()).isEmpty();
    }

    @Test
    void theDroppedPlayerIsNotStartedInTheSameMessage() {
        check(rosteringRodriguez().lineup(RUNNING_BACK_SLOT, "0")
                .projecting(RosterMoveLeague.RODRIGUEZ, 80)
                .projecting(RosterMoveLeague.DOBBINS, 100)
                .projecting("9509", 10).projecting("5850", 20).projecting("6813", 20));

        assertThat(onlyMessage()).contains("I'd start Dobbins in your empty RB spot this week too");
    }

    @Test
    void noOtherAlertStartsOrSitsTheDroppedPlayer() {
        check(rosteringRodriguez().lineup(RUNNING_BACK_SLOT, RosterMoveLeague.RODRIGUEZ)
                .projecting(RosterMoveLeague.RODRIGUEZ, 60)
                .projecting(RosterMoveLeague.DOBBINS, 160).projecting("9509", 50));

        assertThat(onlyMessage()).contains("I'd start Dobbins in Rodriguez's spot this week too");
        assertThat(eventLog.all()).filteredOn(event -> event.type() == EventType.ALERT_SENT)
                .noneMatch(event -> event.key().contains(":edge:")
                        && event.key().contains(RosterMoveLeague.RODRIGUEZ));
    }
}
