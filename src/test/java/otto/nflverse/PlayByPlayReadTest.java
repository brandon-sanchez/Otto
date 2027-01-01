package otto.nflverse;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PlayByPlayReadTest {

    private static final List<String> COLUMNS = List.of("game_id", "play_id", "week",
            "season_type", "posteam", "defteam", "play_type", "yardline_100", "air_yards",
            "rush_attempt", "two_point_attempt", "receiver_player_id", "rusher_player_id",
            "passer_player_id", "qb_scramble", "down", "half_seconds_remaining", "wp", "xpass",
            "pass", "qb_epa", "cpoe", "receiving_yards", "rushing_yards",
            "run_location", "sack", "qb_hit",
            "yards_after_catch", "xyac_mean_yardage");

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
}
