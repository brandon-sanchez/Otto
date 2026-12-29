package otto.moves;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.ToDoubleFunction;

import otto.lineup.LeagueScoring;
import otto.nflverse.WeeklyStats;

/**
 * One player's games for one team: his targets, carries and points in the
 * user's league, oldest first. Carries are counted for running backs only.
 */
record Workload(String position, List<Game> games) {

    private static final String TARGETS = "rec_tgt";
    private static final String CARRIES = "rush_att";
    private static final String RUNNING_BACK = "RB";

    /** The positions whose work is their targets and carries. */
    static final Set<String> COUNTED = Set.of(RUNNING_BACK, "WR", "TE");

    record Game(int week, Line line) {
    }

    record Line(double targets, double carries, double points) {

        double work() {
            return targets + carries;
        }
    }

    static Workload of(WeeklyStats stats, String gsisId, String team, IntPredicate weeks,
            String position, LeagueScoring scoring) {
        return new Workload(position, stats.rows().stream()
                .filter(row -> row.gsisId().equals(gsisId) && row.team().equals(team)
                        && weeks.test(row.week()))
                .map(row -> new Game(row.week(), line(row, scoring)))
                .sorted(Comparator.comparingInt(Game::week))
                .toList());
    }

    static Line line(WeeklyStats.StatLine row, LeagueScoring scoring) {
        return new Line(row.stats().getOrDefault(TARGETS, 0.0),
                RUNNING_BACK.equals(row.position()) ? row.stats().getOrDefault(CARRIES, 0.0) : 0,
                scoring.price(row.stats(), row.position()).orElse(0.0));
    }

    int count() {
        return games.size();
    }

    Line latest() {
        return games.getLast().line();
    }

    Line perGame() {
        return new Line(average(Line::targets), average(Line::carries), average(Line::points));
    }

    private double average(ToDoubleFunction<Line> stat) {
        return games.stream().map(Game::line).mapToDouble(stat).average().orElse(0);
    }

    boolean counted() {
        return COUNTED.contains(position);
    }

    boolean runningBack() {
        return RUNNING_BACK.equals(position);
    }
}
