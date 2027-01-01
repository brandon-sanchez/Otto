package otto.nflverse;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class PlayByPlayReadTest {

    private static final List<String> COLUMNS = List.of("game_id", "play_id", "week",
            "season_type", "posteam", "defteam", "play_type", "yardline_100", "air_yards",
            "rush_attempt", "two_point_attempt", "receiver_player_id", "rusher_player_id",
            "passer_player_id", "qb_scramble", "down", "half_seconds_remaining", "wp", "xpass",
            "pass", "qb_epa", "cpoe", "receiving_yards", "rushing_yards",
            "run_location", "sack", "qb_hit",
            "yards_after_catch", "xyac_mean_yardage", "qtr", "td_player_id", "first_down",
            "two_point_conv_result", "interception", "fumble_lost", "fumbled_1_player_id",
            "fumbled_1_team", "fumbled_2_player_id", "fumbled_2_team", "fumble_recovery_1_team",
            "fumble_recovery_2_team", "lateral_receiver_player_id", "lateral_receiving_yards", "lateral_rusher_player_id",
            "lateral_rushing_yards", "td_team", "pass_touchdown", "rush_touchdown",
            "kickoff_returner_player_id", "punt_returner_player_id", "def_wp", "desc",
            "penalty_team", "fixed_drive", "passer_player_name", "receiver_player_name",
            "rusher_player_name");

    private static final Map<String, String> PASS = Map.ofEntries(
            Map.entry("game_id", "2026_01_SF_LA"), Map.entry("play_id", "40"),
            Map.entry("week", "1"), Map.entry("season_type", "REG"), Map.entry("posteam", "LA"),
            Map.entry("defteam", "SF"), Map.entry("play_type", "pass"),
            Map.entry("yardline_100", "50"), Map.entry("receiver_player_id", "00-1"),
            Map.entry("passer_player_id", "00-2"), Map.entry("down", "1"),
            Map.entry("half_seconds_remaining", "900"), Map.entry("wp", "0.5"),
            Map.entry("xpass", "0.5"), Map.entry("pass", "1"),
            Map.entry("sack", "0"), Map.entry("qb_hit", "0"));

    private static String pass(Map<String, String> changes) {
        return COLUMNS.stream()
                .map(column -> changes.getOrDefault(column, PASS.getOrDefault(column, "NA")))
                .collect(Collectors.joining(","));
    }

    private static List<PlayByPlay.Row> read(String... lines) {
        String csv = String.join(",", COLUMNS) + "\n" + String.join("\n", lines);
        return Feeds.PLAY_BY_PLAY.read(new FeedSpec.Basis("2026", false),
                Csv.stream(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
    }

    private static <T extends PlayByPlay.Row> List<T> rows(Class<T> kind, String... lines) {
        return read(lines).stream().filter(kind::isInstance).map(kind::cast).toList();
    }

    @Test
    void neutralPlaysAreSummedByOffenseWithBothEndsOfTheWinProbabilityCounted() {
        assertThat(rows(PlayByPlay.NeutralPlays.class,
                pass(Map.of("wp", "0.20", "xpass", "0.75")),
                pass(Map.of("wp", "0.80", "xpass", "0.25", "pass", "0", "play_type", "run")),
                pass(Map.of("posteam", "SF", "defteam", "LA", "xpass", "0.6")),
                pass(Map.of("wp", "0.19")), pass(Map.of("wp", "0.81")),
                pass(Map.of("half_seconds_remaining", "120")),
                pass(Map.of("half_seconds_remaining", "121", "xpass", "0.5"))))
                .containsExactly(
                        new PlayByPlay.NeutralPlays("2026_01_SF_LA", 1, "LAR", 3, 2, 1.5),
                        new PlayByPlay.NeutralPlays("2026_01_SF_LA", 1, "SF", 1, 1, 0.6));
    }

    @Test
    void aPlayWithNoExpectedPassRateIsLeftOutOfTheNeutralPlays() {
        assertThat(rows(PlayByPlay.NeutralPlays.class, pass(Map.of("xpass", "NA")))).isEmpty();
    }

    @Test
    void aBlankDetailIsUnknownNeverZero() {
        String blank = pass(Map.of("down", "NA", "half_seconds_remaining", "NA"));

        assertThat(rows(PlayByPlay.Opportunity.class, blank)).singleElement()
                .satisfies(target -> assertThat(Arrays.asList(target.down(),
                        target.halfSecondsRemaining(), target.yards())).containsOnlyNulls());
        assertThat(rows(PlayByPlay.Dropback.class, blank)).singleElement()
                .satisfies(dropback -> assertThat(Arrays.asList(dropback.epa(),
                        dropback.completionOverExpected())).containsOnlyNulls());
    }

    @Test
    void aCatchKeepsItsGainAndTheThrowItsValue() {
        String caught = pass(Map.of("receiving_yards", "23", "qb_epa", "1.25", "cpoe", "31.5"));

        assertThat(rows(PlayByPlay.Opportunity.class, caught)).singleElement()
                .satisfies(target -> {
                    assertThat(target.yards()).isEqualTo(23);
                    assertThat(target.down()).isEqualTo(1);
                    assertThat(target.halfSecondsRemaining()).isEqualTo(900);
                    assertThat(target.yardsOverExpectedAfterCatch()).isNull();
                });
        assertThat(rows(PlayByPlay.Dropback.class, caught)).singleElement()
                .satisfies(dropback -> {
                    assertThat(dropback.epa()).isEqualTo(1.25);
                    assertThat(dropback.completionOverExpected()).isEqualTo(31.5);
                });
    }

    @Test
    void aCatchKeepsTheYardsHeGainedBeyondTheExpectedOnes() {
        assertThat(rows(PlayByPlay.Opportunity.class, pass(Map.of("receiving_yards", "23",
                "yards_after_catch", "2", "xyac_mean_yardage", "5.6789")))).singleElement()
                .satisfies(target -> assertThat(target.yardsOverExpectedAfterCatch())
                        .isEqualTo(-3.7));
    }

    @Test
    void aCatchKeepsWhenItHappenedAndWhetherItScored() {
        assertThat(rows(PlayByPlay.Opportunity.class, pass(Map.of("receiving_yards", "46",
                "qtr", "4", "wp", "0.44249", "td_player_id", "00-1", "first_down", "1"))))
                .singleElement().satisfies(target -> {
                    assertThat(target.quarter()).isEqualTo(4);
                    assertThat(target.winProbability()).isEqualTo(0.442);
                    assertThat(target.touchdown()).isTrue();
                    assertThat(target.firstDown()).isTrue();
                });
    }

    @Test
    void turnoversTwoPointTriesAndLateralsAreKeptForWhoeverTheyCountFor() {
        assertThat(rows(PlayByPlay.Extra.class,
                pass(Map.of("interception", "1")),
                pass(Map.of("fumble_lost", "1", "fumbled_1_player_id", "00-1",
                        "fumbled_1_team", "LA", "fumble_recovery_1_team", "SF")),
                pass(Map.of("fumble_lost", "0", "fumbled_1_player_id", "00-1",
                        "fumbled_1_team", "LA", "fumble_recovery_1_team", "LA")),
                pass(Map.of("two_point_attempt", "1", "two_point_conv_result", "success")),
                pass(Map.of("two_point_attempt", "1", "two_point_conv_result", "failure")),
                pass(Map.of("lateral_receiver_player_id", "00-3", "lateral_receiving_yards", "9",
                        "td_player_id", "00-3", "pass_touchdown", "1"))))
                .extracting(PlayByPlay.Extra::kind, PlayByPlay.Extra::gsisId,
                        PlayByPlay.Extra::yards, PlayByPlay.Extra::touchdown)
                .containsExactly(
                        tuple(PlayByPlay.ExtraKind.INTERCEPTION, "00-2", null, null),
                        tuple(PlayByPlay.ExtraKind.LOST_FUMBLE, "00-1", null, null),
                        tuple(PlayByPlay.ExtraKind.TWO_POINT_PASS, "00-2", null, null),
                        tuple(PlayByPlay.ExtraKind.TWO_POINT_CATCH, "00-1", null, null),
                        tuple(PlayByPlay.ExtraKind.LATERAL_CATCH, "00-3", 9, true));
    }

    @Test
    void aFumbleOutOfTheEndZoneIsLostThoughNobodyRecoveredIt() {
        assertThat(rows(PlayByPlay.Extra.class, pass(Map.of("fumble_lost", "1",
                "fumbled_1_player_id", "00-1", "fumbled_1_team", "LA"))))
                .extracting(PlayByPlay.Extra::kind, PlayByPlay.Extra::gsisId)
                .containsExactly(tuple(PlayByPlay.ExtraKind.LOST_FUMBLE, "00-1"));
    }

    @Test
    void aLostFumbleIsHisWhoDroppedItAfterATeammateGotTheFirstOneBack() {
        Map<String, String> twice = Map.of("fumble_lost", "1", "fumbled_1_player_id", "00-1",
                "fumbled_1_team", "LA", "fumble_recovery_1_team", "LA",
                "fumbled_2_player_id", "00-7", "fumbled_2_team", "LA");
        Map<String, String> threeTimes = new HashMap<>(twice);
        threeTimes.put("fumble_recovery_2_team", "LA");

        assertThat(rows(PlayByPlay.Extra.class, pass(twice)))
                .extracting(PlayByPlay.Extra::gsisId).containsExactly("00-7");
        assertThat(rows(PlayByPlay.Extra.class, pass(threeTimes))).isEmpty();
    }

    @Test
    void aReturnTouchdownIsKeptForTheReturnerButNotForADefender() {
        assertThat(rows(PlayByPlay.Extra.class,
                pass(Map.of("play_type", "punt", "receiver_player_id", "NA", "td_player_id",
                        "00-5", "punt_returner_player_id", "00-5", "td_team", "SF",
                        "wp", "0.6", "def_wp", "0.4")),
                pass(Map.of("interception", "1", "td_player_id", "00-6", "td_team", "SF"))))
                .extracting(PlayByPlay.Extra::kind, PlayByPlay.Extra::team,
                        PlayByPlay.Extra::winProbability)
                .containsExactly(
                        tuple(PlayByPlay.ExtraKind.RETURN_TOUCHDOWN, "SF", 0.4),
                        tuple(PlayByPlay.ExtraKind.INTERCEPTION, "LAR", 0.5));
    }

    private static final String HERBERT_TO_JOHNSTON = pass(Map.of("passer_player_name",
            "J.Herbert", "receiver_player_name", "Q.Johnston", "fixed_drive", "5"));

    private static String wiped(Map<String, String> changes) {
        Map<String, String> row = new HashMap<>(Map.of("play_id", "60", "play_type", "no_play",
                "receiver_player_id", "NA", "passer_player_id", "NA", "penalty_team", "LA",
                "fixed_drive", "5", "desc", "\"(7:44) (Shotgun) 10-J.Herbert pass short middle to "
                        + "1-Q.Johnston for 3 yards, TOUCHDOWN NULLIFIED by Penalty.\""));
        row.putAll(changes);
        return pass(row);
    }

    @Test
    void aTouchdownAPenaltyTookBackIsKeptApartFromTheRealOnes() {
        assertThat(rows(PlayByPlay.WipedTouchdown.class, HERBERT_TO_JOHNSTON,
                wiped(Map.of()))).containsExactly(new PlayByPlay.WipedTouchdown("2026_01_SF_LA",
                        "60", 1, "LAR", PlayByPlay.Kind.TARGET, "00-2", "00-1", 3, null, false,
                        false, false));
    }

    @Test
    void aWipedTouchdownSaysWhenHeScoredLaterOnTheDrive() {
        assertThat(rows(PlayByPlay.WipedTouchdown.class, HERBERT_TO_JOHNSTON, wiped(Map.of()),
                pass(Map.of("play_id", "80", "fixed_drive", "5", "td_player_id", "00-1"))))
                .singleElement().matches(PlayByPlay.WipedTouchdown::scoredLater);
        assertThat(rows(PlayByPlay.WipedTouchdown.class, HERBERT_TO_JOHNSTON, wiped(Map.of()),
                pass(Map.of("play_id", "80", "fixed_drive", "7", "td_player_id", "00-1"))))
                .singleElement().matches(touchdown -> !touchdown.scoredLater());
    }

    @Test
    void aWipedTouchdownSaysWhenItsPasserScoredLaterOnTheDrive() {
        String threwAnother = pass(Map.of("play_id", "80", "fixed_drive", "5", "td_player_id",
                "00-9", "receiver_player_id", "00-9", "pass_touchdown", "1"));
        String ranItIn = pass(Map.of("play_id", "80", "fixed_drive", "5", "play_type", "run",
                "td_player_id", "00-2", "rush_touchdown", "1"));
        String someoneElseRanItIn = pass(Map.of("play_id", "80", "fixed_drive", "5", "play_type",
                "run", "td_player_id", "00-9", "rush_touchdown", "1"));

        assertThat(rows(PlayByPlay.WipedTouchdown.class, HERBERT_TO_JOHNSTON, wiped(Map.of()),
                threwAnother)).singleElement().matches(touchdown -> !touchdown.scoredLater()
                        && touchdown.passerScoredLater());
        assertThat(rows(PlayByPlay.WipedTouchdown.class, HERBERT_TO_JOHNSTON, wiped(Map.of()),
                ranItIn)).singleElement().matches(PlayByPlay.WipedTouchdown::passerScoredLater);
        assertThat(rows(PlayByPlay.WipedTouchdown.class, HERBERT_TO_JOHNSTON, wiped(Map.of()),
                someoneElseRanItIn)).singleElement()
                .matches(touchdown -> !touchdown.passerScoredLater());
    }

    @Test
    void aRunCalledBackDownfieldKeepsTheYardsThatStillCounted() {
        assertThat(rows(PlayByPlay.WipedTouchdown.class, wiped(Map.of("play_type", "run",
                "rusher_player_id", "00-7", "rusher_player_name", "B.Purdy", "rushing_yards", "35",
                "first_down", "1",
                "desc", "\"(1:52) (Shotgun) 13-B.Purdy scrambles left end for 45 yards, "
                        + "TOUCHDOWN NULLIFIED by Penalty.\"")))).containsExactly(
                new PlayByPlay.WipedTouchdown("2026_01_SF_LA", "60", 1, "LAR",
                        PlayByPlay.Kind.CARRY, null, "00-7", 45, 35, true, false, false));
    }

    @Test
    void aTouchdownIsNotCalledWipedOnAnyoneElsesPenaltyOrAGuessedName() {
        assertThat(rows(PlayByPlay.WipedTouchdown.class, HERBERT_TO_JOHNSTON,
                wiped(Map.of("penalty_team", "SF")), wiped(Map.of("penalty_team", "NA"))))
                .isEmpty();
        assertThat(rows(PlayByPlay.WipedTouchdown.class, HERBERT_TO_JOHNSTON,
                pass(Map.of("receiver_player_id", "00-8", "receiver_player_name", "Q.Johnston")),
                wiped(Map.of()))).isEmpty();
    }
}
