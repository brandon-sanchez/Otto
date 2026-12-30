package otto.moves;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import otto.nflverse.WeeklyStats;

/**
 * What a player did with his work over some games: a game's catches and yards,
 * and all his touchdowns. A quarterback's passing counts; a receiver's doesn't.
 */
record Production(String position, int games, double catches, double yards, int touchdowns) {

    static final String QUARTERBACK = "QB";

    private static final List<String> YARDS = List.of("rec_yd", "rush_yd");
    private static final List<String> TOUCHDOWNS = List.of("rec_td", "rush_td");

    /** Adds up the games already chosen for {@code workload}. */
    static Production of(WeeklyStats stats, String gsisId, Workload workload) {
        Set<Integer> weeks = workload.games().stream().map(Workload.Game::week)
                .collect(Collectors.toSet());
        List<Map<String, Double>> lines = stats.rows().stream()
                .filter(row -> row.gsisId().equals(gsisId) && weeks.contains(row.week()))
                .map(WeeklyStats.StatLine::stats)
                .toList();
        boolean passes = QUARTERBACK.equals(workload.position());
        double yards = sum(lines, YARDS) + (passes ? sum(lines, List.of("pass_yd")) : 0);
        double touchdowns = sum(lines, TOUCHDOWNS) + (passes ? sum(lines, List.of("pass_td")) : 0);
        int games = Math.max(1, workload.count());
        return new Production(workload.position(), workload.count(),
                sum(lines, List.of("rec")) / games, yards / games, (int) Math.round(touchdowns));
    }

    boolean catchesFirst() {
        return "WR".equals(position) || "TE".equals(position);
    }

    private static double sum(List<Map<String, Double>> lines, List<String> stats) {
        return lines.stream().flatMap(line -> stats.stream().map(line::get))
                .filter(value -> value != null).mapToDouble(Double::doubleValue).sum();
    }
}
