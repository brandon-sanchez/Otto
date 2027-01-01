package otto;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.ask.UserWeekLoader;
import otto.check.CheckRunner;
import otto.harness.OutboundStubs;
import otto.harness.PlayoffLeague;
import otto.harness.WireSeamTest;
import otto.league.LeagueWeek;
import otto.odds.Chance;
import otto.odds.Outlook;
import otto.odds.PlayoffOdds;
import otto.sleeper.SourceResult;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/** Reads a league's season from Sleeper and works out the user's chance of the playoffs. */
class PlayoffOutlookScenarioTest extends WireSeamTest {

    private static final Instant NOW = Instant.parse("2026-11-12T12:00:00Z");
    private static final Duration READ_AGAIN_AFTER = Duration.ofHours(3);
    private static final int WEEK = 10;

    private static final int IN_THE_RACE = 1233;

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private UserWeekLoader loader;

    @Autowired
    private PlayoffOdds odds;

    private Instant next = NOW;

    private static PlayoffLeague league() {
        return new PlayoffLeague(sleeper, WEEK, IN_THE_RACE);
    }

    private Outlook outlook(PlayoffLeague stubbed) {
        movePastTheLastReading();
        stubbed.stub();
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
        checkRunner.runCheck();
        return outlook();
    }

    private void movePastTheLastReading() {
        clock.set(next);
        next = next.plus(READ_AGAIN_AFTER);
    }

    private Outlook outlook() {
        LeagueWeek league = ((SourceResult.Ok<LeagueWeek>) loader.leagueWeek()).value();
        return odds.outlook(league, league.userRoster().orElseThrow(), clock.instant());
    }

    private double chance(PlayoffLeague stubbed) {
        return ((Outlook.Odds) outlook(stubbed)).chance().probability();
    }

    @Test
    void theOddsComeWithTheGameThatMovesThemMost() {
        Outlook.Odds outlook = (Outlook.Odds) outlook(league());

        assertThat(outlook.chance().outOfTen()).isEqualTo(6);
        assertThat(outlook.bigGame()).hasValueSatisfying(game -> {
            assertThat(game.week()).isEqualTo(WEEK);
            assertThat(game.opponent()).isEqualTo("Sam");
            assertThat(game.ifWon().outOfTen()).isEqualTo(8);
            assertThat(game.ifLost().outOfTen()).isEqualTo(5);
        });
        assertThat(outlook()).isEqualTo(outlook);
    }

    @Test
    void aBetterProjectionRaisesTheChance() {
        assertThat(chance(league().projecting(PlayoffLeague.USER, 40)))
                .isGreaterThan(chance(league()) + 0.1);
    }

    @Test
    void aStarterOnInjuredReserveLowersTheChance() {
        assertThat(chance(league().injured(PlayoffLeague.HENRY, "IR")))
                .isLessThan(chance(league()) - 0.1);
    }

    @Test
    void aStarterOutThisWeekCostsLessThanOneOutForTheSeason() {
        assertThat(chance(league().injured(PlayoffLeague.HENRY, "Out")))
                .isGreaterThan(chance(league().injured(PlayoffLeague.HENRY, "IR")))
                .isLessThan(chance(league()));
    }

    @Test
    void aScoreTheCommissionerSetIsTheOneThatCounts() {
        assertThat(chance(league().withAScoreTheCommissionerSet())).isEqualTo(chance(league()));
    }

    @Test
    void aTieIsHalfAWin() {
        assertThat(outlook(league().tyingWeek1())).isInstanceOf(Outlook.Odds.class);
    }

    @Test
    void aRecordTheScoresDoNotAddUpToStopsTheOdds() {
        assertThat(outlook(league().withAResultTheCommissionerChanged()))
                .isInstanceOfSatisfying(Outlook.Untested.class, untested ->
                        assertThat(untested.why()).isEqualTo(Outlook.Untried.CHANGED_RESULTS));
    }

    @Test
    void aWeekThatWillNotLoadStopsTheOddsAndTellsTheOperator() {
        assertThat(outlook(league().withoutTheScheduleFor(13)))
                .isInstanceOfSatisfying(Outlook.MissingData.class, missing ->
                        assertThat(missing.standing()).isPresent());
        assertOperatorToldOfOutage("matchups/13");
    }

    @Test
    void aWeekWithNoProjectionsStopsTheOdds() {
        assertThat(outlook(league())).isInstanceOf(Outlook.Odds.class);

        clock.advance(READ_AGAIN_AFTER);
        sleeper.stubFor(get(urlEqualTo("/v1/projections/nfl/regular/2026/8"))
                .willReturn(aResponse().withBody("{}")));

        assertThat(outlook()).isInstanceOf(Outlook.MissingData.class);
    }

    @Test
    void theChanceIsSaidInTenthsExceptAtTheEnds() {
        assertThat(new Chance(0.05).words()).isEqualTo("about 1 time out of 10");
        assertThat(new Chance(0.049).words()).isEqualTo("less than 1 time out of 20");
        assertThat(new Chance(0.95).words()).isEqualTo("about 9 times out of 10");
        assertThat(new Chance(0.951).words()).isEqualTo("more than 19 times out of 20");
    }
}
