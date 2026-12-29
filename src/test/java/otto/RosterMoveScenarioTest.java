package otto;

import java.time.Duration;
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

class RosterMoveScenarioTest extends WireSeamTest {

    private static final Instant AFTER_THE_TRADE = Instant.parse("2026-10-14T18:00:00Z");

    private static final Instant AFTER_WEEK_16 = Instant.parse("2026-12-29T18:00:00Z");

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private EventLog eventLog;

    private RosterMoveLeague week(int week, Instant now) {
        clock.set(now);
        NflverseStubs.rosterMovesThrough(nflverse, week - 1);
        return new RosterMoveLeague(sleeper, week, now);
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

    private void onlyMoveReads(String message, String why) {
        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts())
                .containsEntry("text", message)
                .containsEntry("why", why));
        assertThat(Spacing.breathe(message)).isEqualTo(message);
        assertThat(Spacing.breathe(why)).isEqualTo(why);
    }

    @Test
    void aStarterWhoWasJustTradedIsWorthBenchingUntilHePlays() {
        check(week(6, AFTER_THE_TRADE).startingHarrison());

        onlyMoveReads("""
                🔁 <b>Bench Marvin Harrison Jr. this week if you can.</b> Houston just traded for \
                him, and I can't tell yet how much they'll use him.

                Don't drop him. I'll check again after his first game there.""",
                "Players traded mid-season usually get less work at first. Since 2017 they've "
                        + "gone from about 10 targets and carries a game to 7 in their first two "
                        + "games.");
    }

    @Test
    void aBenchedPlayerWhoWasJustTradedStaysOnTheBench() {
        check(week(6, AFTER_THE_TRADE).benchingHarrison());

        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts().get("text"))
                .startsWith("🔁 <b>Keep Marvin Harrison Jr. on your bench this week.</b> Houston"));
    }

    @Test
    void theFirstGameForHisNewTeamBringsTheCheckTheAlertPromised() {
        check(week(7, AFTER_THE_TRADE.plus(Duration.ofDays(7))).startingHarrison());

        onlyMoveReads("""
                🔁 <b>Bench Marvin Harrison Jr. for now.</b> He didn't get enough work in his \
                first game for Houston to trust him yet.

                Don't drop him yet. That was only one game.""", """
                He had 4 targets and scored 6.4 points in his first game for Houston.

                He averaged 3 targets and 4.9 points a game in Arizona.""");
    }

    @Test
    void aTradeThatIsWorkingOutSaysToKeepStartingHim() {
        check(week(13, Instant.parse("2026-12-01T18:00:00Z")).startingHarrison());

        onlyMoveReads("🔁 <b>Keep starting Marvin Harrison Jr.</b> He's scoring about twice as "
                + "much since the trade to Houston.", """
                He went from 3 targets a game in Arizona to 4 in Houston, and from 4.9 points a \
                game to 8.6.

                He's had 4.0 and 16.3 in his last two.""");
    }

    @Test
    void theFreeAgentWhoTookAnInjuredStartersWorkIsWorthAdding() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster());

        onlyMoveReads("""
                ➕ <b>Pick up Tank Bigsby.</b> Saquon Barkley is on injured reserve and can't \
                play again this regular season.

                Move Barkley to your IR spot, then use his roster spot on Bigsby. The Eagles \
                split the work without Barkley, and Bigsby did more with it.""", """
                Last week AJ Dillon had 14 carries and 4 targets for 7.8 points. Bigsby had 12 \
                carries and 2 targets for 13.7.

                That's only one game, so the split could change.""");
    }

    @Test
    void thePickupSaysHowToMakeRoom() {
        check(week(17, AFTER_WEEK_16).withBarkleyOnTheUsersReserve());

        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts().get("text"))
                .contains("\n\nYou have an open roster spot for him. The Eagles split"));
    }

    @Test
    void aRedraftManagerWithNoReserveSlotIsToldToDropHim() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster().withNoReserveSlots());

        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts().get("text"))
                .contains("Drop Barkley to make room, because he can't help you again this season."));
    }

    @Test
    void aDynastyManagerIsNeverToldToDropHim() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster().withNoReserveSlots()
                .dynasty());

        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts().get("text"))
                .contains("You'll need to drop someone to make room for him.")
                .doesNotContain("Drop Barkley"));
    }

    @Test
    void aTeammateARivalHoldsIsNeverThePickup() {
        check(week(17, AFTER_WEEK_16).startingBarkley().rivalRosters(RosterMoveLeague.BIGSBY));

        assertThat(moves()).singleElement().satisfies(event -> assertThat(event.facts().get("text"))
                .startsWith("➕ <b>Pick up AJ Dillon.</b>")
                .endsWith("The Eagles split the work without Barkley, and Dillon is still "
                        + "available."));
    }

    @Test
    void nothingIsSentWhenTheUserAlreadyHasTheTeammate() {
        check(week(17, AFTER_WEEK_16).startingBarkley().userRosters(RosterMoveLeague.DILLON));

        assertThat(moves()).isEmpty();
    }

    @Test
    void movesThatInvolveNobodyOnTheRosterSendNothing() {
        check(week(17, AFTER_WEEK_16));

        assertThat(moves()).isEmpty();
    }

    @Test
    void theSameMoveIsNeverSentTwice() {
        RosterMoveLeague league = week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster();
        check(league);
        clock.advance(Duration.ofHours(2));

        checkRunner.runCheck();

        assertThat(moves()).hasSize(1);
    }
}
