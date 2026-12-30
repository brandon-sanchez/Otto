package otto;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.check.CheckRunner;
import otto.events.Event;
import otto.events.EventLog;
import otto.events.EventType;
import otto.harness.AdviceStubs;
import otto.harness.Fixtures;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.RosterMoveLeague;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

class RosterMoveEdgeCaseScenarioTest extends WireSeamTest {

    private static final Instant AFTER_THE_TRADE = Instant.parse("2026-10-14T18:00:00Z");
    private static final Instant AFTER_WEEK_16 = Instant.parse("2026-12-29T18:00:00Z");

    private static final String JACOBS = "5850";
    private static final String WILSON = "8112";
    private static final String EDGE = "alert:edge:2026-w6:5850-over-11628";

    private static final String BARKLEY_GSIS = "00-0034844";
    private static final String BIGSBY_GSIS = "00-0038555";
    private static final String DILLON_GSIS = "00-0036265";

    private static final String STATS =
            Fixtures.read("nflverse/stats-player-week-roster-moves.csv");
    private static final String TRANSACTIONS = Fixtures.read("nflverse/transactions-2026.csv");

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
        AdviceStubs.llmRecommends(llm, new AdviceStubs.Swap(JACOBS, "Josh Jacobs", "12.5",
                RosterMoveLeague.HARRISON, "Marvin Harrison Jr.", "11.0", "1.5", "FLEX"));
        feeds.updateIfDue();
        checkRunner.runCheck();
    }

    private void checkWhileTelegramIsDown(RosterMoveLeague league) {
        league.stub();
        OutboundStubs.llmPhrases(llm, "Another alert.");
        telegram.resetAll();
        telegram.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(500)));
        feeds.updateIfDue();
        checkRunner.runCheck();
        telegram.resetAll();
    }

    private List<String> sent() {
        return eventLog.all().stream()
                .filter(event -> event.type() == EventType.ALERT_SENT)
                .map(Event::key)
                .filter(key -> key.startsWith("alert:roster-move:")
                        || key.startsWith("alert:edge:"))
                .toList();
    }

    private String onlyMove() {
        List<Event> moves = eventLog.all().stream()
                .filter(event -> event.type() == EventType.ALERT_SENT)
                .filter(event -> event.key().startsWith("alert:roster-move:"))
                .toList();
        assertThat(moves).hasSize(1);
        return moves.getFirst().facts().get("text");
    }

    private void statsAre(String... rows) {
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.STATS_2026_PATH)).willReturn(aResponse()
                .withBody(STATS.lines().findFirst().orElseThrow() + "\n"
                        + String.join("\n", rows) + "\n")));
    }

    private void alsoMoved(String row) {
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.TRANSACTIONS_2026_PATH))
                .willReturn(aResponse()
                        .withBody(TRANSACTIONS.stripTrailing() + "\n" + row + "\n")));
    }

    private static String back(String gsisId, int week, int carries, int targets) {
        List<String> columns = List.of(STATS.lines().findFirst().orElseThrow().split(","));
        String[] cells = STATS.lines().filter(line -> line.contains("Bigsby")).findFirst()
                .orElseThrow().split(",", -1);
        Map.of("player_id", gsisId, "week", String.valueOf(week), "team", "PHI",
                        "carries", String.valueOf(carries), "targets", String.valueOf(targets),
                        "receiving_yards", "50")
                .forEach((column, value) -> cells[columns.indexOf(column)] = value);
        return String.join(",", cells);
    }

    @Test
    void aSuggestionThatFailedToSendIsDroppedOnceItsPlayerIsOut() {
        RosterMoveLeague league = week(6, AFTER_THE_TRADE).startingHarrison();
        checkWhileTelegramIsDown(league);
        clock.advance(Duration.ofMinutes(30));

        check(league.injured(JACOBS, "Out"));

        assertThat(sent()).isEmpty();
    }

    @Test
    void aPickupThatFailedToSendDescribesTheRosterAsItIsNow() {
        RosterMoveLeague league = week(17, AFTER_WEEK_16).withBarkleyOnTheUsersReserve();
        checkWhileTelegramIsDown(league);
        clock.advance(Duration.ofMinutes(30));

        check(league.withAFullRoster().userRosters("9901").userRosters("9902"));

        assertThat(onlyMove()).contains("You'll need to drop someone to make room.");
    }

    @Test
    void oneBenchPlayerReplacesOnlyOneOfTwoTradedStarters() {
        RosterMoveLeague league = week(6, AFTER_THE_TRADE).startingHarrison()
                .projecting(WILSON, 119);
        alsoMoved("2026,2026-10-12,trades,TR01,Traded,00-0037740,WIL1,Garrett Wilson,Garrett,"
                + "Wilson,PIT,NYJ");

        check(league);

        assertThat(onlyMove()).contains("Start Josh Jacobs over Marvin Harrison Jr.");
    }

    @Test
    void aSwapTheBenchEdgeAlreadyAskedForIsNotRepeated() {
        RosterMoveLeague league = week(6, AFTER_THE_TRADE).startingHarrison()
                .projecting(RosterMoveLeague.HARRISON, 110);
        check(league.onTeam(RosterMoveLeague.HARRISON, "ARI"));
        clock.advance(Duration.ofHours(26));

        check(league.onTeam(RosterMoveLeague.HARRISON, "HOU")
                .projecting(RosterMoveLeague.HARRISON, 120));

        assertThat(sent()).containsExactly(EDGE);
    }

    @Test
    void aSwapTheRosterMoveAskedForIsNotRepeatedByTheBenchEdge() {
        RosterMoveLeague league = week(6, AFTER_THE_TRADE).startingHarrison()
                .projecting(RosterMoveLeague.HARRISON, 120);
        check(league);
        clock.advance(Duration.ofHours(2));

        check(league.projecting(RosterMoveLeague.HARRISON, 110));

        assertThat(sent()).containsExactly("alert:roster-move:traded:11628:2026-10-12");
    }

    @Test
    void anInjuredPlayerWhoHadNoWorkLeavesNoneToPickUp() {
        RosterMoveLeague league = week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster();
        statsAre(back(BARKLEY_GSIS, 15, 0, 1), back(BIGSBY_GSIS, 15, 5, 1),
                back(BIGSBY_GSIS, 16, 15, 3));

        check(league);

        assertThat(sent()).isEmpty();
    }

    @Test
    void aFreeAgentWhoAlwaysHadTheWorkDidNotTakeIt() {
        RosterMoveLeague league = week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster();
        statsAre(back(BARKLEY_GSIS, 15, 12, 2), back(BIGSBY_GSIS, 15, 15, 3),
                back(BIGSBY_GSIS, 16, 15, 3));

        check(league);

        assertThat(sent()).isEmpty();
    }

    @Test
    void twoInjuredTeammatesSuggestOnePickupOnce() {
        RosterMoveLeague league = week(17, AFTER_WEEK_16).startingBarkley()
                .userRosters(RosterMoveLeague.DILLON).injured(RosterMoveLeague.DILLON, "IR");
        statsAre(back(BARKLEY_GSIS, 15, 12, 2), back(DILLON_GSIS, 15, 11, 1),
                back(BIGSBY_GSIS, 16, 15, 2));
        alsoMoved("2026,2026-12-23,reserve-list,RE01,Reserve/Injured,00-0036265,DIL,AJ Dillon,AJ,"
                + "Dillon,PHI,PHI");

        check(league);

        assertThat(onlyMove()).contains("Pick up Tank Bigsby.");
    }

    @Test
    void followingTheAdviceNeverLeadsToTheOppositeAdvice() {
        check(week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster()
                .projecting(RosterMoveLeague.BIGSBY, 136));
        clock.advance(Duration.ofHours(2));

        check(new RosterMoveLeague(sleeper, 17, AFTER_WEEK_16).withBarkleyOnTheUsersReserve()
                .lineup(2, JACOBS).userRosters(RosterMoveLeague.BIGSBY)
                .projecting(RosterMoveLeague.BIGSBY, 136));

        assertThat(onlyMove()).contains("this week I'd start Josh Jacobs");
        assertThat(sent()).noneMatch(key -> key.contains("9225-over-5850"));
    }

    @Test
    void aSlotAlreadyLeftEmptyIsFilled() {
        check(week(17, AFTER_WEEK_16).withBarkleyOnTheUsersReserve().lineup(2, "0"));

        assertThat(onlyMove()).contains("this week I'd start Bijan Robinson in your empty RB spot.");
        assertThat(eventLog.all()).filteredOn(event -> event.type() == EventType.ALERT_SENT)
                .extracting(event -> event.facts().get("text")).containsOnly(onlyMove());
    }

    @Test
    void aSlotOttoCannotReadIsOnlyFilledFromTheSamePosition() {
        String love = "8135";
        check(week(17, AFTER_WEEK_16).slotType(6, "WRRB_FLEX").startingBarkleyIn(6)
                .lineup(8, WILSON).userRosters(WILSON).projecting(love, 200));

        assertThat(onlyMove()).contains("this week I'd start Josh Jacobs in Barkley's spot.");
    }

    @Test
    void aBenchPlayerFillsOneSlotWhenATradeAndAnInjuryBothNeedHim() {
        RosterMoveLeague league = week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster()
                .projecting(WILSON, 119);
        alsoMoved("2026,2026-12-28,trades,TR01,Traded,00-0037740,WIL1,Garrett Wilson,Garrett,"
                + "Wilson,PIT,NYJ");

        check(league);

        assertThat(eventLog.all()).filteredOn(event -> event.key().startsWith("alert:roster-move:"))
                .extracting(event -> event.facts().get("text"))
                .anyMatch(text -> text.contains("Start Josh Jacobs over Garrett Wilson"))
                .anyMatch(text -> text.contains("I'd start Bigsby in Barkley's spot"));
    }

    @Test
    void aBenchPlayerFillingASlotIsNotAlsoSwappedForSomeoneElse() {
        check(week(17, AFTER_WEEK_16).startingBarkleyIn(6).projecting("4034", 90));

        assertThat(onlyMove()).contains("this week I'd start Josh Jacobs in Barkley's spot.");
        assertThat(sent()).noneMatch(key -> key.contains(":5850-over-"));
    }

    @Test
    void oneGoodGameIsNotRecentForm() {
        RosterMoveLeague league = week(17, AFTER_WEEK_16).startingBarkley().withAFullRoster()
                .projecting(RosterMoveLeague.BIGSBY, 136);
        statsAre(back(BARKLEY_GSIS, 15, 15, 3), back(BIGSBY_GSIS, 16, 14, 2),
                back("00-0035700", 16, 20, 5).replace(",PHI,", ",GB,"));

        check(league);

        assertThat(onlyMove()).contains("I'd start Bigsby in Barkley's spot this week too");
    }
}
