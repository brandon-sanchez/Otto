package otto.dynasty;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import otto.lineup.LeagueScoring;
import otto.nflverse.Coverage;
import otto.nflverse.WeeklyStats;

import static org.assertj.core.api.Assertions.assertThat;

class SeasonFormTest {

    private static final Instant AT = Instant.parse("2026-12-30T12:00:00Z");

    private static WeeklyStats sevenGames() {
        return new WeeklyStats("2026", false, AT, AT, new Coverage(1, List.of()),
                IntStream.rangeClosed(1, 7).mapToObj(week -> new WeeklyStats.StatLine("back",
                        "Chase Brown", "RB", "CIN", "BAL", week, null,
                        Map.of("rush_yd", 20.0))).toList());
    }

    @Test
    void nobodyIsAStarWhileTheLeaguesScoringIsUnknown() {
        assertThat(SeasonForm.of(sevenGames(), "back", new LeagueScoring(Map.of()))).isEmpty();
        assertThat(SeasonForm.of(sevenGames(), "back", new LeagueScoring(Map.of("rush_yd", 0.1))))
                .isPresent();
    }
}
