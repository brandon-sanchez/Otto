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

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

class PlayerOutlookScenarioTest extends WireSeamTest {

    private static final Instant AFTER_ETIENNE_SIGNED = Instant.parse("2026-03-16T18:00:00Z");
    private static final Instant AFTER_WEEK_16 = Instant.parse("2026-12-29T18:00:00Z");

    private static final String PRICED = """
            [{"player": {"name": "Kenneth Walker III", "sleeperId": "8151", "position": "RB"},
              "value": %d, "overallRank": 1, "positionRank": 1, "trend30Day": 0}]
            """;

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private EventLog eventLog;

    private RosterMoveLeague dynastyInMarch() {
        clock.set(AFTER_ETIENNE_SIGNED);
        NflverseStubs.outlooksThrough(nflverse, 0);
        return new RosterMoveLeague(sleeper, 1, AFTER_ETIENNE_SIGNED).dynasty().beforeTheDraft()
                .userRosters(RosterMoveLeague.KAMARA);
    }

    private RosterMoveLeague keeperInTheFinal() {
        clock.set(AFTER_WEEK_16);
        NflverseStubs.outlooksThrough(nflverse, 16);
        priced(9000);
        return new RosterMoveLeague(sleeper, 17, AFTER_WEEK_16).keeper().endingInWeek17()
                .userRosters(RosterMoveLeague.WALKER);
    }

    private static void priced(int value) {
        fantasyCalc.stubFor(get(urlPathEqualTo("/values/current"))
                .withQueryParam("isDynasty", equalTo("true"))
                .willReturn(aResponse().withBody(PRICED.formatted(value))));
        fantasyCalc.stubFor(get(urlPathEqualTo("/values/current"))
                .withQueryParam("isDynasty", equalTo("false"))
                .willReturn(aResponse().withBody(PRICED.formatted(9000))));
    }

    private void check(RosterMoveLeague league) {
        league.stub();
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "Another alert.");
        feeds.updateIfDue();
        checkRunner.runCheck();
    }

    private List<Event> outlooks() {
        return eventLog.all().stream()
                .filter(event -> event.type() == EventType.ALERT_SENT)
                .filter(event -> event.key().startsWith("alert:roster-move:crowded:")
                        || event.key().startsWith("alert:roster-move:keep:"))
                .toList();
    }

    private void onlyOutlookReads(String message, String why) {
        assertThat(outlooks()).singleElement().satisfies(event -> assertThat(event.facts())
                .containsEntry("text", message)
                .containsEntry("why", why));
        assertThat(Spacing.breathe(message)).isEqualTo(message);
        assertThat(Spacing.breathe(why)).isEqualTo(why);
    }

    @Test
    void anAgingDynastyPlayerWithANewRivalIsWorthTrading() {
        check(dynastyInMarch());

        onlyOutlookReads("""
                🔁 <b>See what you can get for Alvin Kamara.</b>

                The Saints signed Travis \
                Etienne, who will probably take a lot of his work. Kamara is 30, so I'd trade \
                him before his value drops.""", """
                Etienne averaged 18 carries and targets a game last season, and Kamara averaged \
                15.""");
    }

    @Test
    void theDynastyAdviceIsSentOnce() {
        RosterMoveLeague league = dynastyInMarch();
        check(league);
        clock.advance(Duration.ofDays(1));

        check(league);

        assertThat(outlooks()).hasSize(1);
    }

    @Test
    void anOldSigningIsNotDynastyNews() {
        RosterMoveLeague league = dynastyInMarch();
        clock.set(AFTER_ETIENNE_SIGNED.plus(Duration.ofDays(45)));

        check(league);

        assertThat(outlooks()).isEmpty();
    }

    @Test
    void aRedraftManagerHearsNothingBeforeTheDraft() {
        clock.set(AFTER_ETIENNE_SIGNED);
        NflverseStubs.outlooksThrough(nflverse, 0);

        check(new RosterMoveLeague(sleeper, 1, AFTER_ETIENNE_SIGNED).beforeTheDraft()
                .userRosters(RosterMoveLeague.KAMARA));

        assertThat(eventLog.all()).noneMatch(event -> event.type() == EventType.ALERT_SENT);
    }

    @Test
    void aKeeperWhoTookOffWithHisNewTeamIsWorthKeeping() {
        check(keeperInTheFinal());

        onlyOutlookReads("""
                🔁 <b>Plan to keep Kenneth Walker III.</b>

                He's been scoring about twice as much \
                since he signed with Kansas City, so I'd hold on to him for next year.""", """
                He went from 11.3 points a game in Seattle last season to 22.3, and from 15 \
                carries and targets a game to 24.

                Those points are in full PPR scoring. I also checked what keeping him costs in \
                your league, and he's still worth it.""");
    }

    @Test
    void aPlayerWhoCostsMoreThanHeIsWorthIsNotAKeeper() {
        RosterMoveLeague league = keeperInTheFinal();
        priced(0);

        check(league);

        assertThat(outlooks()).isEmpty();
    }

    @Test
    void keeperAdviceWaitsForTheLastWeek() {
        clock.set(AFTER_WEEK_16);
        NflverseStubs.outlooksThrough(nflverse, 16);
        priced(9000);

        check(new RosterMoveLeague(sleeper, 17, AFTER_WEEK_16).keeper()
                .userRosters(RosterMoveLeague.WALKER));

        assertThat(outlooks()).isEmpty();
    }
}
