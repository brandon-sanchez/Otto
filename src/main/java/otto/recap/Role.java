package otto.recap;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.stream.IntStream;

import otto.matchup.Position;
import otto.nflverse.Passing;
import otto.nflverse.PlayerUsage;
import otto.nflverse.PlayerUsage.Game;

/**
 * Whether a player still gets the work that made him worth starting. Advice
 * after a bad week rests on this and never on the bad week alone.
 *
 * @param trend what his last few games say about it
 * @param usualShare his average share of his team's passes, or of its carries and
 *        passes for a back, in the games other than the one asked about
 * @param shareBefore his average share before his last {@value #RECENT_GAMES} games
 * @param shareLately his average share over those games
 * @param lastPlayed the last week he played, when his team has played since or he
 *        was the backup in it
 */
record Role(Trend trend, OptionalDouble usualShare, OptionalDouble shareBefore,
        OptionalDouble shareLately, OptionalInt lastPlayed) {

    static final int RECENT_GAMES = 3;

    private static final double SHRUNK = 0.7;
    private static final double SMALL_FOR_A_RECEIVER = 0.10;
    private static final double SMALL_FOR_A_BACK = 0.15;
    private static final double STARTERS_SHARE = 0.5;

    enum Trend {
        STEADY,
        SHRINKING,
        SMALL,
        /** A quarterback someone else threw for in his latest game. */
        BACKUP,
        NOT_PLAYING
    }

    static Role of(PlayerUsage usage, List<Game> games, int week, Position position) {
        List<Game> played = games.stream().sorted(Comparator.comparingInt(Game::week)).toList();
        OptionalDouble usual = average(played.stream().filter(game -> game.week() != week).toList(),
                position);
        int split = Math.max(0, played.size() - RECENT_GAMES);
        OptionalDouble before = average(played.subList(0, split), position);
        OptionalDouble lately = average(played.subList(split, played.size()), position);
        Game last = played.getLast();
        boolean teamPlayedSince = IntStream.rangeClosed(last.week() + 1, latestWeek(usage))
                .anyMatch(later -> usage.team(last.team(), later).stream()
                        .anyMatch(game -> game.volume() != null));
        if (teamPlayedSince && usage.listsEveryGameOf(last.gsisId())) {
            return new Role(Trend.NOT_PLAYING, usual, before, lately,
                    OptionalInt.of(last.week()));
        }
        if (position == Position.QB && threwLittle(usage, last)) {
            return new Role(Trend.BACKUP, usual, before, lately, OptionalInt.of(last.week()));
        }
        boolean shrunk = split >= RECENT_GAMES && before.isPresent() && lately.isPresent()
                && lately.getAsDouble() < SHRUNK * before.getAsDouble();
        boolean small = average(played, position).orElse(1) < (position == Position.RB
                ? SMALL_FOR_A_BACK : SMALL_FOR_A_RECEIVER);
        return new Role(shrunk ? Trend.SHRINKING : small ? Trend.SMALL : Trend.STEADY, usual,
                before, lately, OptionalInt.empty());
    }

    private static boolean threwLittle(PlayerUsage usage, Game game) {
        if (game.passing() == null) {
            return false;
        }
        int team = usage.team(game.team(), game.week()).stream().map(Game::passing)
                .filter(Objects::nonNull).mapToInt(Passing::dropbacks).sum();
        return game.passing().dropbacks() < STARTERS_SHARE * team;
    }

    /** Returns his share of the team's work in one game; empty when no source holds it. */
    static OptionalDouble share(Game game, Position position) {
        PlayerUsage.Volume volume = game.volume();
        if (volume == null || position == Position.QB) {
            return OptionalDouble.empty();
        }
        int his = position == Position.RB ? volume.targets() + volume.carries()
                : volume.targets();
        int team = position == Position.RB ? volume.teamTargets() + volume.teamCarries()
                : volume.teamTargets();
        return team == 0 ? OptionalDouble.empty() : OptionalDouble.of((double) his / team);
    }

    private static OptionalDouble average(List<Game> games, Position position) {
        return games.stream().map(game -> share(game, position))
                .filter(OptionalDouble::isPresent).mapToDouble(OptionalDouble::getAsDouble)
                .average();
    }

    private static int latestWeek(PlayerUsage usage) {
        return usage.playerIds().stream()
                .mapToInt(playerId -> usage.games(playerId).getLast().week()).max().orElse(0);
    }
}
