package otto.recap;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.function.Function;
import java.util.stream.DoubleStream;

import otto.matchup.Position;
import otto.nflverse.PlayerUsage;
import otto.nflverse.PlayerUsage.Game;
import otto.nflverse.PlayerUsage.Passes;
import otto.recap.BadWeekWording.Facts;

/**
 * Explains a player's bad week: his own drops, passes he couldn't have caught,
 * too little work, or none of those.
 *
 * <p>These reasons look back and never forecast, so nothing here feeds a projection
 * or a ranking, and the advice rests on the player's role. Drops and catchable
 * passes early in a season don't say how a player scores later in it.
 */
public final class BadWeeks {

    private static final int FEW_PASSES = 3;
    private static final int CLEARLY_DROPPED = 2;
    private static final double CLEARLY_FEWER_CATCHABLE = 0.15;
    private static final double HALF = 0.5;
    private static final double BARELY = 0.6;
    private static final double QUIET = 0.7;
    private static final double CLEARLY_BETTER = 1.15;

    private static final int RECEIVERS_LET_HIM_DOWN = 4;
    private static final double LESS_ACCURATE = 0.10;
    static final int THREW_IT_AWAY = 2;

    private static final int PLAYERS_TO_COMPARE = 10;
    private static final int REGULARLY_THROWN_TO = 3;

    private BadWeeks() {
    }

    enum Cause {
        GOOD_WEEK,
        BETTER_THAN_USUAL,
        BARELY_PLAYED,
        DROPS,
        DROPS_AND_PASSES,
        PASSES,
        QUIET,
        RECEIVERS_DROPPED,
        HIS_THROWS,
        NOT_CHARTED,
        NOTHING_STANDS_OUT
    }

    /**
     * Explains one player's week.
     *
     * @param stats what he recorded in it, by Sleeper's stat keys
     * @return empty when nflverse holds no game of his in that week
     */
    public static Optional<Explanation> explain(PlayerWeek asked, PlayerUsage usage,
            Map<String, Double> stats) {
        List<Game> games = usage.games(asked.gsisId());
        return games.stream().filter(game -> game.week() == asked.week()).findFirst()
                .map(game -> {
                    Facts facts = facts(asked, game, games, usage, stats);
                    return BadWeekWording.write(facts, cause(facts));
                });
    }

    private static Facts facts(PlayerWeek asked, Game game, List<Game> games, PlayerUsage usage,
            Map<String, Double> stats) {
        Function<Game, Passes> side = asked.position() == Position.QB
                ? Game::thrown : Game::targeted;
        List<Game> others = games.stream().filter(each -> each != game).toList();
        return new Facts(asked, game, stats, Optional.ofNullable(side.apply(game)),
                Passes.over(others, side), typicalShare(usage, asked.position()),
                Role.of(usage, games, asked.week(), asked.position()),
                average(others.stream().filter(each -> each.volume() != null)
                        .mapToDouble(each -> work(each.volume(), asked.position()))),
                average(others.stream().filter(each -> each.snaps() != null)
                        .mapToDouble(each -> each.snaps().share())));
    }

    static int work(PlayerUsage.Volume volume, Position position) {
        return volume.targets() + (position == Position.RB ? volume.carries() : 0);
    }

    private static Cause cause(Facts facts) {
        PlayerWeek asked = facts.asked();
        if (asked.finish().isPresent() && asked.teams().isPresent()
                && asked.finish().getAsInt() <= asked.teams().getAsInt()) {
            return Cause.GOOD_WEEK;
        }
        boolean better = asked.points().isPresent() && asked.usual().isPresent()
                && asked.points().getAsDouble()
                        > CLEARLY_BETTER * asked.usual().getAsDouble();
        if (better && asked.worthStarting()) {
            return Cause.BETTER_THAN_USUAL;
        }
        PlayerUsage.Snaps snaps = facts.game().snaps();
        if (snaps != null && facts.usualSnapShare().isPresent()
                && snaps.share() < BARELY * facts.usualSnapShare().getAsDouble()) {
            return Cause.BARELY_PLAYED;
        }
        Optional<Cause> thrown = facts.week().flatMap(passes -> asked.position() == Position.QB
                ? byQuarterback(passes, facts) : byReceiver(passes, facts.typicalShare()));
        if (thrown.isPresent()) {
            return thrown.get();
        }
        if (asked.position() == Position.QB && facts.stat("pass_int") >= THREW_IT_AWAY) {
            return Cause.HIS_THROWS;
        }
        if (better) {
            return Cause.BETTER_THAN_USUAL;
        }
        if (gotLittleWork(facts)) {
            return Cause.QUIET;
        }
        return facts.week().isEmpty() && asked.position() != Position.RB
                ? Cause.NOT_CHARTED : Cause.NOTHING_STANDS_OUT;
    }

    private static boolean gotLittleWork(Facts facts) {
        Position position = facts.asked().position();
        OptionalDouble share = Role.share(facts.game(), position);
        if (share.isEmpty() || facts.role().usualShare().isEmpty()
                || facts.usualWork().isEmpty()) {
            return false;
        }
        int work = work(facts.game().volume(), position);
        double usual = facts.usualWork().getAsDouble();
        return share.getAsDouble() < QUIET * facts.role().usualShare().getAsDouble()
                && work < QUIET * usual && work < Math.round(usual);
    }

    private static Optional<Cause> byReceiver(Passes passes, OptionalDouble typical) {
        boolean dropped = passes.dropped() >= CLEARLY_DROPPED;
        boolean offTarget = passes.passes() - passes.catchable() >= FEW_PASSES
                && passes.catchableShare()
                        <= typical.orElse(HALF + CLEARLY_FEWER_CATCHABLE) - CLEARLY_FEWER_CATCHABLE;
        return offTarget ? Optional.of(dropped ? Cause.DROPS_AND_PASSES : Cause.PASSES)
                : dropped ? Optional.of(Cause.DROPS) : Optional.empty();
    }

    private static Optional<Cause> byQuarterback(Passes passes, Facts facts) {
        if (passes.dropped() >= RECEIVERS_LET_HIM_DOWN) {
            return Optional.of(Cause.RECEIVERS_DROPPED);
        }
        return facts.otherGames().passes() > 0 && passes.catchableShare()
                <= facts.otherGames().catchableShare() - LESS_ACCURATE
                ? Optional.of(Cause.HIS_THROWS) : Optional.empty();
    }

    private static OptionalDouble typicalShare(PlayerUsage usage, Position position) {
        int weeks = usage.playerIds().stream().flatMap(id -> usage.games(id).stream())
                .filter(game -> game.targeted() != null).mapToInt(Game::week).max().orElse(0);
        double[] shares = usage.playerIds().stream()
                .filter(id -> Position.of(usage.games(id).getLast().position())
                        .filter(position::equals).isPresent())
                .map(id -> Passes.over(usage.games(id), Game::targeted))
                .filter(passes -> passes.passes() >= Math.max(1, REGULARLY_THROWN_TO * weeks))
                .mapToDouble(Passes::catchableShare).sorted().toArray();
        return position == Position.QB || shares.length < PLAYERS_TO_COMPARE
                ? OptionalDouble.empty()
                : OptionalDouble.of((shares[(shares.length - 1) / 2] + shares[shares.length / 2])
                        / 2);
    }

    private static OptionalDouble average(DoubleStream values) {
        return values.average();
    }
}
