package otto.matchup;

import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class RankWordsTest {

    private static final Ranking.Weeks WEEKS_1_TO_12 = new Ranking.Weeks("2026", false, 1, 12);

    /** Thirty-two defenses; "D1" allows the fewest points, so it ranks 1st. */
    private static Ranking defenses(RankedStat stat) {
        return Ranking.rank(stat, Position.WR, WEEKS_1_TO_12, IntStream.rangeClosed(1, 32)
                .mapToObj(n -> new Ranking.Measurement("D" + n, "D" + n, 10.0 + n, 11))
                .toList());
    }

    private static Ranking.Placement place(Ranking ranking, int rank) {
        return ranking.placement("D" + rank).orElseThrow();
    }

    @ParameterizedTest
    @CsvSource({
            "1, 🔴 <b>1st</b> against WRs, a tough matchup for wide receivers",
            "8, 🔴 <b>8th</b> against WRs, a tough matchup for wide receivers",
            "9, 🟠 <b>9th</b> against WRs, a tricky matchup for wide receivers",
            "16, 🟠 <b>16th</b> against WRs, a tricky matchup for wide receivers",
            "17, 🟡 <b>17th</b> against WRs, an OK matchup for wide receivers",
            "24, 🟡 <b>24th</b> against WRs, an OK matchup for wide receivers",
            "25, 🟢 <b>25th</b> against WRs, an easy matchup for wide receivers",
            "32, 🟢 <b>32nd</b> against WRs, an easy matchup for wide receivers"})
    void aDefenseRankCarriesTheDotAndTheWordOfItsBand(int rank, String line, String words) {
        Ranking ranking = defenses(DefenseStat.POINTS_ALLOWED);

        assertThat(RankWords.matchupLine(ranking, place(ranking, rank))).contains(line);
        assertThat(RankWords.matchup(ranking, place(ranking, rank))).isEqualTo(words);
    }

    @Test
    void aRemainingScheduleReadsAsHowHardItIs() {
        Ranking ranking = defenses(ScheduleStat.REMAINING_SCHEDULE);

        assertThat(RankWords.matchupLine(ranking, place(ranking, 3)))
                .contains("🔴 <b>3rd</b> hardest remaining schedule for WRs");
        assertThat(RankWords.matchup(ranking, place(ranking, 30)))
                .isEqualTo("an easy remaining schedule for wide receivers");
    }

    @Test
    void aPlayersOwnStatHasNoMatchupLineAndNoColourWord() {
        Ranking ranking = Ranking.rank(PlayerStat.TARGETS_PER_GAME, Position.WR, WEEKS_1_TO_12,
                List.of(new Ranking.Measurement("a", "A", 9.0, 11),
                        new Ranking.Measurement("b", "B", 6.0, 11),
                        new Ranking.Measurement("c", "C", 3.0, 11)));

        assertThat(RankWords.matchupLine(ranking, ranking.placement("a").orElseThrow())).isEmpty();
        assertThat(RankWords.matchup(ranking, ranking.placement("a").orElseThrow()))
                .isEqualTo("good news for his fantasy output");
        assertThat(RankWords.matchup(ranking, ranking.placement("c").orElseThrow()))
                .isEqualTo("bad news for his fantasy output");
    }
}
