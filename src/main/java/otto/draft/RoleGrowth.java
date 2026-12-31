package otto.draft;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.ToDoubleFunction;

/**
 * How much more a player gets the ball over the NFL's last six weeks than he
 * did earlier in the season.
 *
 * @param since the first of those six weeks
 * @param before his average game earlier in the season
 * @param lately his average game over the six weeks
 * @param games how many of those weeks he played
 * @param team the team he played his last game for
 */
record RoleGrowth(int since, Average before, Average lately, int games, String team) {

    private static final int WEEKS = 6;
    private static final int GAMES_BEFORE = 3;
    private static final int GAMES_LATELY = 4;

    static final int FIRST_WEEK = GAMES_BEFORE + GAMES_LATELY;

    private static final double GREW_BY_RATIO = 1.5;
    private static final double ENOUGH_TARGETS = 5;
    private static final double ENOUGH_FOR_A_BACK = 10;

    /** @param work targets for a receiver or tight end, and carries too for a back */
    record Game(int week, String team, double work, double points) {
    }

    record Average(double work, double points) {

        private static Average of(List<Game> games) {
            return new Average(mean(games, Game::work), mean(games, Game::points));
        }

        private static double mean(List<Game> games, ToDoubleFunction<Game> part) {
            return games.stream().mapToDouble(part).average().orElseThrow();
        }
    }

    /**
     * Returns the growth when it is a real one: enough games on both sides,
     * at least half again as much work, enough of it to start, and more
     * points to show for it.
     *
     * @param latest the last week anyone has played
     */
    static Optional<RoleGrowth> of(List<Game> games, String position, int latest) {
        int since = latest - WEEKS + 1;
        List<Game> before = games.stream().filter(game -> game.week() < since).toList();
        List<Game> lately = games.stream().filter(game -> game.week() >= since).toList();
        if (before.size() < GAMES_BEFORE || lately.size() < GAMES_LATELY) {
            return Optional.empty();
        }
        RoleGrowth growth = new RoleGrowth(since, Average.of(before), Average.of(lately),
                lately.size(), lately.stream().max(Comparator.comparingInt(Game::week))
                        .orElseThrow().team());
        boolean grew = growth.lately().work() >= GREW_BY_RATIO * growth.before().work()
                && growth.lately().work() >= ("RB".equals(position) ? ENOUGH_FOR_A_BACK
                        : ENOUGH_TARGETS)
                && growth.lately().points() > growth.before().points();
        return grew ? Optional.of(growth) : Optional.empty();
    }

    /** Returns how much more work he gets, such as "about twice as much". */
    String howMuchMore() {
        double times = before.work() == 0 ? Double.MAX_VALUE : lately.work() / before.work();
        if (times >= 2.5) {
            return "more than twice as much";
        }
        return times >= 1.85 ? "about twice as much" : "a lot more";
    }
}
