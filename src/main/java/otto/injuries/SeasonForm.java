package otto.injuries;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.stream.Stream;

import otto.nflverse.NflverseStore;
import otto.nflverse.WeeklyStats;

final class SeasonForm {

    /** Standard full-PPR scoring, which every injury table here was counted in. */
    private static final Map<String, Double> FULL_PPR = Map.ofEntries(
            Map.entry("pass_yd", 0.04), Map.entry("pass_td", 4.0), Map.entry("pass_int", -2.0),
            Map.entry("pass_2pt", 2.0), Map.entry("rush_yd", 0.1), Map.entry("rush_td", 6.0),
            Map.entry("rush_2pt", 2.0), Map.entry("rec", 1.0), Map.entry("rec_yd", 0.1),
            Map.entry("rec_td", 6.0), Map.entry("rec_2pt", 2.0), Map.entry("fum_lost", -2.0));

    private SeasonForm() {
    }

    static OptionalDouble pointsPerGame(NflverseStore nflverse, String gsisId, int week) {
        return games(nflverse, gsisId, week)
                .mapToDouble(row -> FULL_PPR.entrySet().stream()
                        .mapToDouble(stat -> stat.getValue()
                                * row.stats().getOrDefault(stat.getKey(), 0.0))
                        .sum())
                .average();
    }

    static OptionalInt lastPlayed(NflverseStore nflverse, String gsisId, int week) {
        return games(nflverse, gsisId, week).mapToInt(WeeklyStats.StatLine::week).max();
    }

    /** Returns his last game this season, counting one already played in {@code week}. */
    static Optional<WeeklyStats.StatLine> lastGame(NflverseStore nflverse, String gsisId,
            int week) {
        return games(nflverse, gsisId, week + 1)
                .max(Comparator.comparingInt(WeeklyStats.StatLine::week));
    }

    private static Stream<WeeklyStats.StatLine> games(NflverseStore nflverse, String gsisId,
            int week) {
        return nflverse.weeklyStats().filter(stats -> !stats.priorSeasonFinal())
                .map(WeeklyStats::rows).stream()
                .flatMap(List::stream)
                .filter(row -> row.gsisId().equals(gsisId) && row.week() < week);
    }
}
