package otto;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.advice.ToolAnswer;
import otto.ask.LeagueRankLookup;
import otto.ask.StatLeaders;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lists of the league leaders in one stat, asked for in chat.
 *
 * The leaders weekly stats hold twelve pass catchers over weeks 1 and 2:
 * every third one a tight end. Leader 1's WOPR is 0.80 in week 1 and
 * each next one's 0.05 lower, and every player's is 0.02 higher in
 * week 2, so the season order runs 1 to 12.
 */
class StatLeadersScenarioTest extends WireSeamTest {

    private static final String TOP_TEN = """
            <b>Top 10 players in WOPR</b> (weeks 1 to 2 of 2026)

            🟢 1. Leader TE 1 (TE) · <b>0.81</b> WOPR in 2 games
            🟢 2. Leader WR 2 (WR) · <b>0.76</b> WOPR in 2 games
            🟢 3. Leader WR 3 (WR) · <b>0.71</b> WOPR in 2 games
            🟡 4. Leader TE 4 (TE) · <b>0.66</b> WOPR in 2 games
            🟡 5. Leader WR 5 (WR) · <b>0.61</b> WOPR in 2 games
            🟡 6. Leader WR 6 (WR) · <b>0.56</b> WOPR in 2 games
            🟠 7. Leader TE 7 (TE) · <b>0.51</b> WOPR in 2 games
            🟠 8. Leader WR 8 (WR) · <b>0.46</b> WOPR in 2 games
            🟠 9. Leader WR 9 (WR) · <b>0.41</b> WOPR in 2 games
            🔴 10. Leader TE 10 (TE) · <b>0.36</b> WOPR in 2 games""";

    private static final String TOOL_RESULT = "\"role\":\"tool\"";

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private LeagueRankLookup ranks;

    @Autowired
    private TelegramWebhook webhook;

    private void leadersStored() {
        SleeperStubs.healthyInSeason(sleeper);
        NflverseStubs.healthy(nflverse);
        OutboundStubs.telegramOk(telegram);
        NflverseStubs.stubCsv(nflverse, NflverseStubs.STATS_2026_PATH,
                "nflverse/stats-player-week-leaders.csv");
        feeds.updateIfDue();
    }

    @Test
    void theTopTenInAnAdvancedStatComeAcrossEveryPositionWithTheirSamples() {
        leadersStored();

        ToolAnswer<StatLeaders.Answer> answer = ranks.leaders("wopr", "all", null, null, null);

        assertThat(answer.facts().message()).isEqualTo(TOP_TEN);
        assertThat(answer.facts().leaders()).hasSize(10).first().satisfies(first -> {
            assertThat(first.rank()).isEqualTo("1st");
            assertThat(first.sample()).isEqualTo("2 games");
        });
    }

    @Test
    void aListCoversOnePositionOverASpanOfWeeks() {
        leadersStored();

        StatLeaders.Answer tightEnds = ranks.leaders("WOPR", "tight ends", 5, 2, 2).facts();

        assertThat(tightEnds.message()).isEqualTo("""
                <b>All 4 tight ends with WOPR</b> (week 2 of 2026)

                🟢 1. Leader TE 1 · <b>0.82</b> WOPR in 1 game
                🟡 2. Leader TE 4 · <b>0.67</b> WOPR in 1 game
                🟠 3. Leader TE 7 · <b>0.52</b> WOPR in 1 game
                🔴 4. Leader TE 10 · <b>0.37</b> WOPR in 1 game""");
    }

    @Test
    void aSeasonOnlyStatOrAnUnknownStatIsSaidPlainly() {
        leadersStored();

        assertThat(ranks.leaders("pressured_rate", "QB", null, 2, 3).unavailable())
                .isEqualTo("I can only rank pressured rate over the whole season so far.");
        assertThat(ranks.leaders("vibes", null, null, null, null).unavailable())
                .contains("vibes").contains("air_yards");
    }

    @Test
    void theListReachesTheUserWordForWord() {
        leadersStored();
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_stat_leaders",
                "{\"stat\":\"wopr\",\"position\":\"all\"}", "Here are your leaders.");

        assertThat(webhook.handle(WEBHOOK_SECRET,
                OutboundStubs.textMessage("Who leads all players in WOPR?")))
                .isEqualTo(WebhookResult.OK);

        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing(OutboundStubs.jsonString(TOP_TEN))));
        llm.verify(0, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing(TOOL_RESULT)));
    }

    @Test
    void quarterbackEfficiencyLeadersComeWithTheirDropbacks() {
        SleeperStubs.healthyInSeason(sleeper);
        NflverseStubs.healthy(nflverse);
        NflverseStubs.pressureSeason(nflverse);
        feeds.updateIfDue();

        assertThat(ranks.leaders("epa per dropback", "QB", 2, null, null).facts().message())
                .isEqualTo("""
                        <b>Top 2 quarterbacks in EPA per dropback</b> (weeks 1 to 4 of 2026)

                        🟢 1. Jordan Love · <b>0.20</b> EPA per dropback on 132 dropbacks
                        🟡 2. Josh Allen · <b>0.15</b> EPA per dropback on 101 dropbacks""");
        assertThat(ranks.lookup("epa_per_dropback", "QB", "Cooper Rush").facts().askedNote())
                .isEqualTo("Cooper Rush is not ranked: 46 dropbacks is under the 56 dropbacks "
                        + "the ranking needs.");
    }

    @Test
    void explosivePlayLeadersAreCountedFromThePlayByPlay() {
        SleeperStubs.healthyInSeason(sleeper);
        NflverseStubs.isaiahLikelysSeason(nflverse);
        feeds.updateIfDue();

        assertThat(ranks.leaders("long_receptions", "all", 5, null, null).facts().message())
                .contains("Isaiah Likely").contains("<b>4</b> 20+ yard receptions in 4 games");
        assertThat(ranks.leaders("explosive_runs", "RB", 5, null, null).facts().message())
                .contains("Derrick Henry").contains("<b>3</b> 10+ yard runs in 4 games");
        assertThat(ranks.leaders("average_depth_of_target", "TE", 5, null, null).facts().message())
                .contains("Isaiah Likely")
                .contains("<b>8.7</b> average depth of target on 22 targets");
    }

    @Test
    void goalLineAndThirdDownLeadersAreCountedFromThePlayByPlay() {
        SleeperStubs.healthyInSeason(sleeper);
        NflverseStubs.isaiahLikelysSeason(nflverse);
        feeds.updateIfDue();

        assertThat(ranks.leaders("inside_ten_carries", "RB", 5, null, null).facts().message())
                .contains("Derrick Henry").contains("<b>3</b> inside-10 carries in 4 games");
        assertThat(ranks.leaders("inside_five_carries", "RB", 5, 1, 1).facts().message())
                .contains("<b>1</b> inside-5 carry in 1 game");
        assertThat(ranks.leaders("third_down_target_share", "all", 5, 1, 1).facts().message())
                .contains("Isaiah Likely")
                .contains("<b>50%</b> third-down target share on 1 third-down target");
    }
}
