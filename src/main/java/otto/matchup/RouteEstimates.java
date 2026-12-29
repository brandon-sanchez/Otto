package otto.matchup;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

import otto.nflverse.NflverseStore;
import otto.nflverse.PlayByPlay;
import otto.nflverse.PlayerUsage;
import otto.nflverse.WeeklyStats;

/**
 * Estimates this season's routes for each running back, receiver and tight end,
 * from his snap counts and his team's dropbacks.
 *
 * <p>An estimate is the pass plays he was on the field for. It counts a play he
 * stayed in to block on, so his true routes can be fewer and his true per-route
 * rates higher.
 *
 * <p>The size of role and number of games an estimate needs are the ones at
 * which it held on the 2025 season: nine in ten players within 10% of the
 * participation file for a figure, and within 15% for a range. Only his whole
 * season so far is given as a figure; his last four games missed the 10%.
 */
public final class RouteEstimates {

    private static final int GAMES_FOR_A_FIGURE = 4;

    private static final double RANGE_ERROR = 0.15;

    private static final int ONE_GAME_ERROR = 5;

    /**
     * Each position's least-squares weights, fitted on 2023 and 2024
     * participation data, and the fewest estimated routes a game at which a
     * figure and a range hold.
     */
    private enum Fit {
        WR(0.091, 0.184, 0.672, 0.210, 0.160, 18, 12),
        TE(0.227, 0.116, 0.475, 0.275, 1.007, 25, 18),
        RB(0.125, 0.375, 0.293, 0.217, 0.993, 20, 15);

        private final double fewest;
        private final double most;
        private final double even;
        private final double targets;
        private final double targetRate;
        private final int figureRole;
        private final int rangeRole;

        Fit(double fewest, double most, double even, double targets, double targetRate,
                int figureRole, int rangeRole) {
            this.fewest = fewest;
            this.most = most;
            this.even = even;
            this.targets = targets;
            this.targetRate = targetRate;
            this.figureRole = figureRole;
            this.rangeRole = rangeRole;
        }

        double routes(Work work, double seasonTargetRate) {
            double estimate = fewest * work.fewest() + most * work.most() + even * work.even()
                    + targets * work.targets() + targetRate * work.even() * seasonTargetRate;
            return Math.clamp(estimate, work.fewest(), work.most());
        }
    }

    /**
     * Bounds on his pass plays in one game. A carry is never on a dropback, and
     * he can't be on the field for more runs than his team ran.
     *
     * @param even his dropbacks had he played runs and passes alike
     */
    private record Work(double fewest, double most, double even, int targets, double yards) {

        static Work of(int snaps, int teamSnaps, int dropbacks, PlayerUsage.Volume volume,
                double yards) {
            double fewest = Math.max(volume.targets(), snaps - Math.max(0, teamSnaps - dropbacks));
            double most = Math.max(fewest, Math.min(snaps - volume.carries(), dropbacks));
            return new Work(fewest, most, (double) snaps * dropbacks / teamSnaps,
                    volume.targets(), yards);
        }
    }

    public sealed interface Estimate {

        /**
         * @param weeks the weeks it covers, oldest first
         * @param perGame his routes in an average game
         * @param targetsPerRoute null over a single game, which has too few
         *        routes for a rate
         * @param yardsPerRoute null over a single game
         */
        record Shown(List<Integer> weeks, Span perGame, Span targetsPerRoute,
                Span yardsPerRoute) implements Estimate {

            public Shown {
                weeks = List.copyOf(weeks);
            }
        }

        /** @param reason why there is none, in words fit for the model to repeat */
        record Hidden(String reason) implements Estimate {
        }
    }

    /** An estimated figure, or the range it lies in when {@code low} is under {@code high}. */
    public record Span(double low, double high) {

        static Span of(double figure) {
            return new Span(figure, figure);
        }

        private Span within(List<Work> games) {
            return new Span(Math.max(low, sum(games, Work::fewest)),
                    Math.min(high, sum(games, Work::most)));
        }

        private Span per(int games) {
            return new Span(low / games, high / games);
        }

        private Span into(double count) {
            return new Span(Math.min(count / high, count / low),
                    Math.max(count / high, count / low));
        }
    }

    private record TeamWeek(String team, int week) {
    }

    private record PlayerWeek(String gsisId, int week) {
    }

    private final PlayerUsage usage;
    private final Map<TeamWeek, Integer> dropbacks = new HashMap<>();
    private final Map<TeamWeek, PlayerUsage.Snaps> busiest = new HashMap<>();
    private final Map<PlayerWeek, Double> receivingYards = new HashMap<>();

    private RouteEstimates(PlayerUsage usage) {
        this.usage = usage;
    }

    static RouteEstimates from(NflverseStore store, PlayerUsage usage) {
        RouteEstimates estimates = new RouteEstimates(usage);
        store.playByPlay().filter(plays -> plays.season().equals(usage.season()))
                .map(PlayByPlay::dropbacks).orElse(List.of())
                .forEach(play -> estimates.dropbacks.merge(
                        new TeamWeek(play.offense(), play.week()), 1, Integer::sum));
        usage.playerIds().stream().flatMap(id -> usage.games(id).stream())
                .filter(game -> game.snaps() != null && game.snaps().share() > 0)
                .forEach(game -> estimates.busiest.merge(new TeamWeek(game.team(), game.week()),
                        game.snaps(),
                        (one, other) -> one.offenseSnaps() >= other.offenseSnaps() ? one : other));
        store.weeklyStats().map(WeeklyStats::rows).orElse(List.of())
                .forEach(line -> estimates.receivingYards.put(
                        new PlayerWeek(line.gsisId(), line.week()),
                        line.stats().getOrDefault("rec_yd", 0.0)));
        return estimates;
    }

    /**
     * Estimates one player's routes over some of his games.
     *
     * @param position RB, WR or TE
     * @param games games of his from the usage these estimates were built from;
     *        one whose snaps, targets or plays aren't stored is left out
     */
    public Estimate over(String gsisId, Position position, List<PlayerUsage.Game> games) {
        if (usage.priorSeasonFinal()) {
            return new Estimate.Hidden("no game of this season is final yet, and Otto doesn't "
                    + "estimate his role from last season");
        }
        Map<Integer, Work> held = work(games);
        if (held.isEmpty()) {
            return new Estimate.Hidden("Otto has no snap counts, targets and play-by-play "
                    + "stored together for his games");
        }
        Fit fit = Fit.valueOf(position.name());
        List<Work> work = List.copyOf(held.values());
        double targetRate = targetRate(List.copyOf(work(usage.games(gsisId)).values()));
        List<Integer> weeks = held.keySet().stream().sorted().toList();
        double routes = sum(work, game -> fit.routes(game, targetRate));
        double perGame = routes / weeks.size();
        if (perGame < fit.rangeRole) {
            return new Estimate.Hidden("he is on the field for too few pass plays for the "
                    + "estimate to be close");
        }
        if (weeks.size() == 1) {
            return new Estimate.Shown(weeks, new Span(routes - ONE_GAME_ERROR,
                    routes + ONE_GAME_ERROR).within(work), null, null);
        }
        boolean fullTime = perGame >= fit.figureRole;
        if (!fullTime && weeks.size() < GAMES_FOR_A_FIGURE) {
            return new Estimate.Hidden("it takes %d games to estimate a part-time role"
                    .formatted(GAMES_FOR_A_FIGURE));
        }
        boolean wholeSeason = weeks.size() == work(usage.games(gsisId)).size();
        Span total = fullTime && wholeSeason && weeks.size() >= GAMES_FOR_A_FIGURE
                ? Span.of(routes)
                : new Span(routes / (1 + RANGE_ERROR), routes / (1 - RANGE_ERROR)).within(work);
        return new Estimate.Shown(weeks, total.per(weeks.size()),
                total.into(sum(work, Work::targets)), total.into(sum(work, Work::yards)));
    }

    private Map<Integer, Work> work(List<PlayerUsage.Game> games) {
        Map<Integer, Work> held = new HashMap<>();
        for (PlayerUsage.Game game : games) {
            TeamWeek teamWeek = new TeamWeek(game.team(), game.week());
            Integer teamDropbacks = dropbacks.get(teamWeek);
            if (game.snaps() == null || game.snaps().offenseSnaps() == 0 || game.volume() == null
                    || teamDropbacks == null) {
                continue;
            }
            PlayerUsage.Snaps top = busiest.get(teamWeek);
            if (top == null) {
                continue;
            }
            held.put(game.week(), Work.of(game.snaps().offenseSnaps(),
                    (int) Math.round(top.offenseSnaps() / top.share()), teamDropbacks,
                    game.volume(), receivingYards.getOrDefault(
                            new PlayerWeek(game.gsisId(), game.week()), 0.0)));
        }
        return held;
    }

    private static double targetRate(List<Work> season) {
        return sum(season, Work::targets) / Math.max(1, sum(season, Work::even));
    }

    private static double sum(List<Work> games, ToDoubleFunction<Work> figure) {
        return games.stream().mapToDouble(figure).sum();
    }
}
