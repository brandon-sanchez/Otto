package otto.analytics;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import otto.matchup.RankWords;
import otto.nflverse.PlayerUsage;
import otto.nflverse.UsageTotals;

/**
 * How a player's share of his team's work has moved, from his earlier games to
 * his latest. Every share Otto calls rising or falling is judged here, by one
 * rule: it moved at least eight points, and further than luck usually moves it.
 *
 * @param comparison both shares with the weeks behind them, such as "38% in
 *        weeks 4 to 5, up from 16% in weeks 1 to 2"
 */
public record ShareTrend(Direction direction, String comparison) {

    private static final int MAX_LATEST_GAMES = 3;

    private static final int MIN_SHARE_CHANGE_PERCENT = 8;

    private static final double MIN_Z_SCORE = 2.0;

    /** Whether the share moved; {@code TOO_EARLY} when it did, but luck could explain it. */
    public enum Direction { RISING, FALLING, STEADY, TOO_EARLY }

    public enum Stat {

        SNAP_SHARE(game -> game.snaps() == null ? null : Share.ofSnaps(game.snaps())),

        TARGET_SHARE(game -> game.volume() == null ? null
                : Share.of(game.volume().targets(), game.volume().teamTargets())),

        CARRY_SHARE(game -> game.volume() == null ? null
                : Share.of(game.volume().carries(), game.volume().teamCarries()));

        private final Function<PlayerUsage.Game, Share> inGame;

        Stat(Function<PlayerUsage.Game, Share> inGame) {
            this.inGame = inGame;
        }
    }

    /**
     * Judges one share over a season's games.
     *
     * @param games one season's games, oldest first
     * @return empty when fewer than two games hold the share
     */
    public static Optional<ShareTrend> of(Stat stat, List<PlayerUsage.Game> games) {
        List<PlayerUsage.Game> held = games.stream()
                .filter(game -> stat.inGame.apply(game) != null)
                .toList();
        if (held.size() < 2) {
            return Optional.empty();
        }
        int latestGames = Math.min(MAX_LATEST_GAMES, held.size() / 2);
        int firstLatestWeek = held.get(held.size() - latestGames).week();
        Map<Boolean, List<PlayerUsage.Game>> byLatest = games.stream()
                .collect(Collectors.partitioningBy(game -> game.week() >= firstLatestWeek));
        return Optional.of(between(part(stat, byLatest.get(true)),
                part(stat, byLatest.get(false))));
    }

    /** Returns the comparison, saying so when it is too early to read a role change into it. */
    public String words() {
        return direction == Direction.TOO_EARLY
                ? comparison + ", but it's too early to tell if his role changed" : comparison;
    }

    private static ShareTrend between(UsageTotals.Part<Share> latest,
            UsageTotals.Part<Share> before) {
        Share now = latest.value();
        Share then = before.value();
        boolean moved = now.isFarFrom(then);
        boolean up = now.value() > then.value();
        Direction direction = !moved ? Direction.STEADY
                : !now.differsBeyondLuck(then) ? Direction.TOO_EARLY
                : up ? Direction.RISING : Direction.FALLING;
        return new ShareTrend(direction, "%s in %s, %s %s in %s".formatted(
                RankWords.percent(now.value()), span(latest),
                !moved ? "about the same as" : up ? "up from" : "down from",
                RankWords.percent(then.value()), span(before)));
    }

    private static UsageTotals.Part<Share> part(Stat stat, List<PlayerUsage.Game> games) {
        Map<Boolean, List<Integer>> weeksByHeld = games.stream()
                .collect(Collectors.partitioningBy(game -> stat.inGame.apply(game) != null,
                        Collectors.mapping(PlayerUsage.Game::week, Collectors.toList())));
        Share total = games.stream()
                .map(stat.inGame)
                .filter(share -> share != null)
                .reduce(Share::plus)
                .orElseThrow();
        return new UsageTotals.Part<>(total, weeksByHeld.get(true), weeksByHeld.get(false));
    }

    private static String span(UsageTotals.Part<?> part) {
        int first = part.counted().getFirst();
        int last = part.counted().getLast();
        return (first == last ? "week " + first : "weeks %d to %d".formatted(first, last))
                + without(part);
    }

    static String without(UsageTotals.Part<?> part) {
        List<Integer> inside = part.missing().stream()
                .filter(week -> week > part.counted().getFirst()
                        && week < part.counted().getLast())
                .toList();
        return inside.isEmpty() ? "" : " (without %s)".formatted(listed(inside));
    }

    static String listed(List<Integer> weeks) {
        return (weeks.size() == 1 ? "week " : "weeks ")
                + weeks.stream().map(String::valueOf).collect(Collectors.joining(", "));
    }

    /** @param trials the independent chances the share was measured over */
    private record Share(int his, int teams, int trials) {

        /**
         * A player stays on or off the field for whole drives, so a game's
         * sixty-odd snaps carry the evidence of about eight chances. ADR-0003
         * records the measurement.
         */
        private static final int SNAP_TRIALS_PER_GAME = 8;

        static Share of(int his, int teams) {
            return new Share(his, teams, teams);
        }

        static Share ofSnaps(PlayerUsage.Snaps snaps) {
            return new Share((int) Math.round(100 * snaps.share()), 100, SNAP_TRIALS_PER_GAME);
        }

        Share plus(Share other) {
            return new Share(his + other.his, teams + other.teams, trials + other.trials);
        }

        double value() {
            return (double) his / teams;
        }

        boolean isFarFrom(Share other) {
            return 100 * Math.abs(his * other.teams - other.his * teams)
                    >= MIN_SHARE_CHANGE_PERCENT * teams * other.teams;
        }

        boolean differsBeyondLuck(Share other) {
            return Math.abs(twoProportionZ(other)) >= MIN_Z_SCORE;
        }

        private double twoProportionZ(Share other) {
            double pooled = (value() * trials + other.value() * other.trials)
                    / (trials + other.trials);
            double standardError = Math.sqrt(
                    pooled * (1 - pooled) * (1.0 / trials + 1.0 / other.trials));
            return (value() - other.value()) / standardError;
        }
    }
}
