package otto;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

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
import otto.storage.JsonStore;
import otto.webhook.TelegramWebhook;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

class PersonnelGroupingsScenarioTest extends WireSeamTest {

    private static final String FLOWERS = "9997";
    private static final String LIKELY = "8150";
    private static final String HARBAUGH = "John Harbaugh";

    /** One game's snaps out of 100: receivers fill 2.7 places, tight ends 1.2, backs 1.05. */
    private static final String LIGHT = "FlowZa00 WR 92,BateRa00 WR 40,Rcvr00 WR 88,Rcvr01 WR 50,"
            + "LikeIs00 TE 78,AndrMa00 TE 42,HenrDe00 RB 60,Back00 HB 40,Full00 FB 5";

    /** One game's snaps out of 100: receivers fill 2 places, tight ends 1.75, backs 1.2. */
    private static final String HEAVY = "FlowZa00 WR 90,BateRa00 WR 30,Rcvr00 WR 80,"
            + "LikeIs00 TE 85,AndrMa00 TE 90,HenrDe00 RB 60,Back00 HB 40,Full00 FB 20";

    @Autowired
    private CheckRunner checkRunner;

    @Autowired
    private NflverseFeedService feeds;

    @Autowired
    private JsonStore jsonStore;

    @Autowired
    private PlayerAnalytics analytics;

    @Autowired
    private TelegramWebhook webhook;

    @BeforeEach
    void ravensSeasonPublished() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.stubJson(sleeper, SleeperStubs.PLAYERS_PATH,
                "sleeper/players-nfl-likely.json", "players-v1");
        NflverseStubs.isaiahLikelysSeason(nflverse);
        OutboundStubs.telegramOk(telegram);
        OutboundStubs.llmPhrases(llm, "An alert.");
    }

    /** Publishes one Ravens game a week from week 1, all under one head coach. */
    private void ravensPlay(String... games) {
        ravensPlay(IntStream.range(0, games.length).mapToObj(game -> HARBAUGH).toList(), games);
    }

    private void ravensPlay(List<String> coaches, String... games) {
        publish(NflverseStubs.SCHEDULE_PATH, IntStream.range(0, games.length)
                .mapToObj(game -> "%s,2026,REG,%d,2026-09-%02d,13:00,CLE,BAL,4,,,Kevin Stefanski,%s"
                        .formatted(gameId(game), game + 1, game + 1, coaches.get(game)))
                .collect(Collectors.joining("\n", "game_id,season,game_type,week,gameday,gametime,"
                        + "away_team,home_team,result,away_qb_id,home_qb_id,away_coach,home_coach\n",
                        "\n")));
        publish(NflverseStubs.SNAPS_2026_PATH, IntStream.range(0, games.length).boxed()
                .flatMap(game -> Stream.of(("JackLa00 QB 100," + games[game]).split(","))
                        .map(line -> line.split(" "))
                        .map(line -> "%s,REG,%d,%s,%s,BAL,%s,%s".formatted(gameId(game), game + 1,
                                line[0], line[1], line[2], Integer.parseInt(line[2]) / 100.0)))
                .collect(Collectors.joining("\n", "game_id,game_type,week,pfr_player_id,position,"
                        + "team,offense_snaps,offense_pct\n", "\n")));
    }

    private static String gameId(int game) {
        return "2026_%02d_CLE_BAL".formatted(game + 1);
    }

    private void publish(String path, String csv) {
        nflverse.stubFor(get(urlEqualTo(path)).willReturn(aResponse().withBody(csv)));
    }

    private Map<String, String> evidence(String id, String playerId, String name,
            String position) {
        List<EvidenceItem> items = analytics.forWeek(OptionalInt.of(8), clock.instant())
                .about(playerId, name, position, "BAL").evidence();
        return items.stream().filter(item -> item.id().equals(id)).findFirst()
                .orElseThrow(() -> new AssertionError("no " + id + " in " + items)).facts();
    }

    private Map<String, String> flowers() {
        return evidence("personnel-" + FLOWERS, FLOWERS, "Zay Flowers", "WR");
    }

    private String whyFlowersHasNone() {
        return evidence("unknown-" + FLOWERS, FLOWERS, "Zay Flowers", "WR")
                .get("personnelGroupings");
    }

    @Test
    void aTeamsGroupingsAreEstimatedFromHowItsSnapsAreSplit() {
        ravensPlay(LIGHT, LIGHT, LIGHT, LIGHT);
        feeds.updateIfDue();

        assertThat(flowers())
                .containsEntry("threeReceivers", "11 personnel (one back, one tight end, three "
                        + "receivers) on about 62% to 82% of plays (estimated)")
                .containsEntry("twoTightEnds", "12 personnel (one back, two tight ends) on about "
                        + "6% to 26% of plays (estimated)")
                .containsEntry("twoOrMoreTightEnds", "two or three tight ends on about 17% of "
                        + "plays; the league average is about 17% (estimated)")
                .containsEntry("weeksCounted", "weeks 1 to 4, recent games counting most")
                .doesNotContainKeys("twoBacks", "extraLineman", "startedOver");
    }

    @Test
    void recentGamesCountMost() {
        ravensPlay(LIGHT, LIGHT, HEAVY, HEAVY);
        feeds.updateIfDue();

        assertThat(flowers().get("threeReceivers")).contains("about 34% to 54%");
        assertThat(flowers().get("twoOrMoreTightEnds")).contains("about 38% of");
    }

    @Test
    void hisShareOfSnapsSaysWhichGroupingsHeStaysOnFor() {
        ravensPlay(LIGHT, LIGHT, LIGHT, LIGHT);
        feeds.updateIfDue();

        assertThat(flowers()).containsEntry("hisPart", "he plays about 92% of snaps, so he "
                + "usually stays on the field for at least half of the plays in 12 personnel "
                + "(estimated)");
        assertThat(evidence("personnel-" + LIKELY, LIKELY, "Isaiah Likely", "TE"))
                .containsEntry("hisPart", "he plays about 78% of snaps, so he is usually on the "
                        + "field for at least half of the plays whether his team uses one tight "
                        + "end or two (estimated)");
    }

    @Test
    void aPartTimeReceiverComesOffForTwoTightEndsAndAMiddlingShareSettlesNothing() {
        String partTime = LIGHT.replace("WR 92", "WR 50").replace("TE 78", "TE 60")
                .replace("TE 42", "TE 60").replace("Rcvr01 WR 50", "Rcvr01 WR 92");
        ravensPlay(partTime, partTime, partTime);
        feeds.updateIfDue();

        assertThat(flowers()).containsEntry("hisPart", "he plays about 50% of snaps, so he is "
                + "usually off the field for at least half of the plays in 12 personnel "
                + "(estimated)");
        assertThat(evidence("personnel-" + LIKELY, LIKELY, "Isaiah Likely", "TE"))
                .containsEntry("hisPart", "unknown: his snaps don't settle which groupings he "
                        + "stays on the field for");
    }

    @Test
    void aNewHeadCoachStartsTheWindowOver() {
        ravensPlay(List.of(HARBAUGH, HARBAUGH, HARBAUGH, "Todd Monken", "Todd Monken",
                "Todd Monken"), LIGHT, LIGHT, LIGHT, HEAVY, HEAVY, HEAVY);
        feeds.updateIfDue();

        assertThat(flowers())
                .containsEntry("startedOver", "only games since Todd Monken's first as head "
                        + "coach, in week 4, are counted")
                .containsEntry("weeksCounted", "weeks 4 to 6, recent games counting most")
                .hasEntrySatisfying("threeReceivers",
                        words -> assertThat(words).contains("about 15% to 35%"))
                .hasEntrySatisfying("twoOrMoreTightEnds",
                        words -> assertThat(words).contains("about 39% to 65%"))
                .hasEntrySatisfying("twoTightEnds",
                        words -> assertThat(words).startsWith("unknown: "))
                .hasEntrySatisfying("twoBacks",
                        words -> assertThat(words).contains("about 2% to 24%"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aStoredCopyWithoutFullbacksGivesNoEstimate() {
        ravensPlay(LIGHT, LIGHT, LIGHT, LIGHT);
        feeds.updateIfDue();
        Map<String, Object> document = jsonStore.read("nflverse-snap-counts-new", Map.class)
                .orElseThrow();
        ((Map<String, Object>) document.get("coverage")).put("contentVersion", 2);
        jsonStore.write("nflverse-snap-counts-new", document);

        assertThat(whyFlowersHasNone()).isEqualTo("unknown: Otto has no snap counts stored that "
                + "include fullbacks");
    }

    @Test
    void aNewHeadCoachWithTwoGamesHasNoEstimate() {
        ravensPlay(List.of(HARBAUGH, HARBAUGH, HARBAUGH, "Todd Monken", "Todd Monken"), LIGHT,
                LIGHT, LIGHT, HEAVY, HEAVY);
        feeds.updateIfDue();

        assertThat(whyFlowersHasNone()).isEqualTo("unknown: Todd Monken's first game as head "
                + "coach was week 4, and it takes 3 games to estimate the groupings he uses");
    }

    @Test
    void aSharpChangeStartsTheWindowOverAndSaysWhatItWas() {
        ravensPlay(LIGHT, LIGHT, LIGHT, HEAVY, HEAVY, HEAVY);
        feeds.updateIfDue();

        assertThat(flowers())
                .containsEntry("weeksCounted", "weeks 4 to 6, recent games counting most")
                .containsEntry("startedOver", "only games since a sharp change in the groupings "
                        + "are counted; in weeks 1 to 3 it was 11 personnel (one back, one tight "
                        + "end, three receivers) on about 62% to 82% of plays "
                        + "(estimated), with two or three tight ends on about 17% (estimated). "
                        + "Changes this sharp have often faded");
    }

    @Test
    void gamesWithMissingSnapRowsAreNotCounted() {
        ravensPlay(LIGHT, LIGHT, "FlowZa00 WR 92,LikeIs00 TE 78");
        feeds.updateIfDue();

        assertThat(whyFlowersHasNone()).isEqualTo("unknown: it takes 3 games with complete snap "
                + "counts to estimate a team's groupings");
    }

    @Test
    void beforeTheSeasonLastYearsGroupingsAreNotGiven() {
        NflverseStubs.beforeAnyGameIsPlayed(nflverse);
        publish(NflverseStubs.STATS_2025_PATH, Fixtures.read(
                "nflverse/stats-player-week-likely.csv").replace("2026", "2025"));
        feeds.updateIfDue();

        assertThat(evidence("unknown-" + LIKELY, LIKELY, "Isaiah Likely", "TE")
                .get("personnelGroupings")).isEqualTo("unknown: no game of this season is "
                        + "final yet, and Otto doesn't estimate a team's groupings from last "
                        + "season");
    }

    @Test
    void aChatAnswerAboutPersonnelIsHeldToCallingItAnEstimate() {
        ravensPlay(LIGHT, LIGHT, LIGHT, LIGHT);
        checkRunner.runCheck();
        feeds.updateIfDue();
        llm.resetAll();
        telegram.resetRequests();
        OutboundStubs.telegramOk(telegram);
        String plain = "Isaiah Likely plays about 78% of snaps, and the Ravens use 11 personnel "
                + "on 62% to 82% of plays.";
        String labelled = "Isaiah Likely plays about 78% of snaps, and the Ravens use 11 "
                + "personnel on an estimated 62% to 82% of plays.";
        OutboundStubs.llmCallsToolThenPhrases(llm, "get_player_stats",
                "{\"player\":\"Isaiah Likely\",\"asked\":\"personnel\"}", "Here you go.");
        OutboundStubs.llmAdvises(llm, answer(plain), answer(labelled));

        webhook.handle(WEBHOOK_SECRET, OutboundStubs.textMessage("what personnel helps Likely?"));

        llm.verify(2, postRequestedFor(urlPathMatching(OutboundStubs.CHAT_COMPLETIONS_PATH))
                .withRequestBody(containing("legalMoves"))
                .withRequestBody(containing("whether his team uses one tight end or two")));
        telegram.verify(1, postRequestedFor(urlEqualTo(OutboundStubs.SEND_MESSAGE_PATH))
                .withRequestBody(containing(labelled)));
    }

    private static String answer(String message) {
        return """
                {"message": %s, "move": null, "players": ["%s"], "claims": []}
                """.formatted(OutboundStubs.jsonString(message), LIKELY);
    }
}
