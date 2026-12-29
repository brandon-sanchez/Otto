package otto;

import java.util.List;
import java.util.OptionalInt;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.advice.EvidenceItem;
import otto.analytics.PlayerAnalytics;
import otto.check.CheckRunner;
import otto.harness.Fixtures;
import otto.harness.NflverseStubs;
import otto.harness.OutboundStubs;
import otto.harness.SleeperStubs;
import otto.harness.WireSeamTest;
import otto.nflverse.NflverseFeedService;
import otto.webhook.TelegramWebhook;
import otto.webhook.WebhookResult;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

/** Isaiah Likely has played weeks 1, 2, 4 and 5, with a bye in week 3. */
class StatTrendScenarioTest extends WireSeamTest {

    private static final String SNAPS = "nflverse/snap-counts-likely.csv";
    private static final String STATS = "nflverse/stats-player-week-likely.csv";

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private PlayerAnalytics analytics;

    @Autowired
    private TelegramWebhook webhook;

    @BeforeEach
    void ravensSeason() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PLAYERS_PATH,
                "sleeper/players-nfl-likely.json", "players-v1");
        SleeperStubs.likelysPlayedWeeks(sleeper);
        NflverseStubs.isaiahLikelysSeason(nflverse);
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
    }

    private void snapCounts(String csv) {
        stub(NflverseStubs.SNAPS_2026_PATH, csv);
    }

    private static void stub(String path, String csv) {
        nflverse.stubFor(get(urlEqualTo(path)).willReturn(aResponse().withBody(csv)));
    }

    private static void dropLines(String path, String fixture, String containing) {
        stub(path, String.join("\n", Fixtures.read(fixture).lines()
                .filter(line -> !line.contains(containing)).toList()));
    }

    private void ask(String arguments) {
        checkRunner.runCheck();
        feeds.updateIfDue();
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_player_stats", arguments,
                "The tool can't answer that.");
        assertThat(webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage(
                "how has his snap share trended?"))).isEqualTo(WebhookResult.OK);
    }

    private static void theUserReads(String message) {
        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing(OutboundStubs.jsonString(message.stripTrailing()))));
        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH)));
    }

    private static void theChatModelIsTold(String reason) {
        llm.verify(1, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing(reason)));
    }

    private String snapShareInHisBundle() {
        return analytics.forWeek(OptionalInt.of(6), clock.instant())
                .about("8150", "Isaiah Likely", "TE", "BAL").evidence().stream()
                .filter(item -> item.id().equals("usage-trend-8150"))
                .map(EvidenceItem::facts)
                .findFirst().orElseThrow().get("snapShare");
    }

    @Test
    void hisSnapShareIsListedByWeekWithTheByeMarked() {
        ask("{\"player\":\"Isaiah Likely\",\"trend\":\"snap_share\"}");

        theUserReads("""
                <b>Isaiah Likely's snap share, 2026</b>
                Week 1: 58% (38 snaps)
                Week 2: 62% (41 snaps)
                Week 3: bye
                Week 4: 66% (45 snaps)
                Week 5: 78% (52 snaps)

                It's too early to call: 72% in weeks 4 to 5, up from 60% in weeks 1 to 2.
                """);
        assertThat(snapShareInHisBundle()).isEqualTo("72% in weeks 4 to 5, up from 60% in "
                + "weeks 1 to 2, but it's too early to tell if his role changed");
    }

    @Test
    void aSnapShareThatLuckRarelyExplainsIsAGrowingRole() {
        snapCounts(Fixtures.read(SNAPS)
                .replace("TE,BAL,PIT,45,0.66", "TE,BAL,PIT,61,0.90")
                .replace("TE,BAL,HOU,52,0.78", "TE,BAL,HOU,62,0.92"));

        ask("{\"player\":\"Isaiah Likely\",\"trend\":\"snap_share\",\"lastGames\":2}");

        theUserReads("""
                <b>Isaiah Likely's snap share, 2026</b>
                Week 4: 90% (61 snaps)
                Week 5: 92% (62 snaps)

                His role is growing: 91% in weeks 4 to 5, up from 60% in weeks 1 to 2.
                """);
        assertThat(snapShareInHisBundle())
                .isEqualTo("91% in weeks 4 to 5, up from 60% in weeks 1 to 2");
    }

    @Test
    void hisTargetShareHoldsSteady() {
        ask("{\"player\":\"Isaiah Likely\",\"trend\":\"target_share\"}");

        theUserReads("""
                <b>Isaiah Likely's target share, 2026</b>
                Week 1: 14% (4 of 28)
                Week 2: 17% (5 of 30)
                Week 3: bye
                Week 4: 18% (6 of 34)
                Week 5: 23% (7 of 31)

                His role is holding steady: 20% in weeks 4 to 5, about the same as 16% in weeks 1 to 2.
                """);
    }

    @Test
    void aPlayerNflverseListsAtAnotherPositionKeepsHisTargets() {
        stub(NflverseStubs.PLAYERS_PATH, Fixtures.read("nflverse/players-likely.csv")
                .replace("LikeIs00,,,,,1998-01-01,TE,TE", "LikeIs00,,,,,1998-01-01,DB,CB"));
        stub(NflverseStubs.STATS_2026_PATH, Fixtures.read(STATS)
                .replace("Isaiah Likely,TE,TE", "Isaiah Likely,CB,DB")
                .replace("CB,DB,2026,4,REG,BAL,PIT,0,0,0,0,0,0,0,0,0,0,4,6,40",
                        "CB,DB,2026,4,REG,BAL,PIT,0,0,0,0,0,0,0,0,0,0,0,0,0"));
        dropLines(NflverseStubs.SNAPS_2026_PATH, SNAPS, "REG,4,Isaiah Likely");
        dropLines(NflverseStubs.PBP_2026_PATH, "nflverse/play-by-play-likely.csv",
                "2026_04_PIT_BAL");
        dropLines(NflverseStubs.EXPECTED_POINTS_2026_PATH, "nflverse/ep-weekly-likely.csv",
                "2026_04_PIT_BAL");

        ask("{\"player\":\"Isaiah Likely\",\"trend\":\"target_share\"}");

        theUserReads("""
                <b>Isaiah Likely's target share, 2026</b>
                Week 1: 14% (4 of 28)
                Week 2: 17% (5 of 30)
                Week 3: bye
                Week 4: no stats stored
                Week 5: 23% (7 of 31)

                His role is holding steady: 23% in week 5, about the same as 16% in weeks 1 to 2.
                """);
    }

    @Test
    void aGamePlayedForHisOldTeamInHisNewTeamsByeWeekIsListed() {
        String stats = Fixtures.read(STATS);
        String week2 = stats.lines().filter(line -> line.contains("Isaiah Likely,TE,TE,2026,2,"))
                .findFirst().orElseThrow();
        stub(NflverseStubs.STATS_2026_PATH, stats.stripTrailing() + "\n"
                + week2.replace(",2026,2,REG,BAL,CIN,", ",2026,3,REG,DEN,LAC,") + "\n");

        ask("{\"player\":\"Isaiah Likely\",\"trend\":\"target_share\"}");

        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing("Week 3: 100% (5 of 5)")));
    }

    @Test
    void aWeekWithNoSnapCountsSaysSo() {
        snapCounts(String.join("\n", Fixtures.read(SNAPS).lines()
                .filter(line -> !line.contains("2026_05_BAL_HOU")).toList()));

        ask("{\"player\":\"Isaiah Likely\",\"trend\":\"snap_share\"}");

        theUserReads("""
                <b>Isaiah Likely's snap share, 2026</b>
                Week 1: 58% (38 snaps)
                Week 2: 62% (41 snaps)
                Week 3: bye
                Week 4: 66% (45 snaps)
                Week 5: no snap counts yet

                His role is holding steady: 66% in week 4, about the same as 60% in weeks 1 to 2.
                """);
    }

    @Test
    void hisPointsAreListedInTheLeaguesScoringWithNoDirection() {
        ask("{\"player\":\"Isaiah Likely\",\"trend\":\"fantasy_points\"}");

        theUserReads("""
                <b>Isaiah Likely's fantasy points in Raising Canes Demon, 2026</b>
                Week 1: 7.5
                Week 2: 10.0
                Week 3: bye
                Week 4: 10.0
                Week 5: 18.5

                Points swing a lot from week to week, so I don't call a direction on them.
                """);
    }

    @Test
    void routesAreNotOfferedAsAStat() {
        ask("{\"player\":\"Isaiah Likely\",\"trend\":\"routes_run\"}");

        theChatModelIsTold("I can show snap share, target share, carry share or fantasy points");
    }

    @Test
    void aTrendOfOneWeekIsRefused() {
        ask("{\"player\":\"Isaiah Likely\",\"trend\":\"snap_share\",\"week\":4}");

        theChatModelIsTold("a trend covers several weeks");
    }

    @Test
    void lastSeasonsWeeksCallNoDirectionNow() {
        NflverseStubs.beforeAnyGameIsPlayed(nflverse);
        for (var file : List.of(
                List.of(NflverseStubs.STATS_2025_PATH, "nflverse/stats-player-week-likely.csv"),
                List.of(NflverseStubs.SCHEDULE_PATH, "nflverse/games-likely.csv"))) {
            nflverse.stubFor(get(urlEqualTo(file.getFirst())).willReturn(aResponse()
                    .withBody(Fixtures.read(file.getLast()).replace("2026", "2025"))));
        }

        ask("{\"player\":\"Isaiah Likely\",\"trend\":\"target_share\"}");

        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing("target share, 2025"))
                .withRequestBody(containing("That's last season")));
    }
}
