package otto.nflverse;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.stream.Collectors;

/**
 * The regular-season schedule for the current season and the one before
 * it, from {@code schedules/games.csv}. It is the one source of what
 * should exist in a week: a feed holds a week when it holds every unit
 * the schedule says that week has.
 *
 * The previous season rides along because the stats and snap feeds read
 * last season's final file until a current-season game is final.
 *
 * @param season the season Sleeper published when this copy was taken
 * @param assetUpdatedAt the release timestamp this copy was taken at
 * @param checkedAt when the hourly timestamp check last ran
 * @param coverage which units the rows hold and when each last changed
 */
public record Schedule(
        String season,
        Instant assetUpdatedAt,
        Instant checkedAt,
        Coverage coverage,
        List<Game> rows) implements NflverseFeed {

    /**
     * One regular-season game, team codes in Sleeper's vocabulary.
     *
     * @param finished true once nflverse has written a result
     * @param homeQuarterback the gsis id of the quarterback who started
     *        for the home team, or null when the file has not named him
     * @param awayQuarterback the same for the away team
     * @param homeCoach the home team's head coach, or null when unnamed
     * @param awayCoach the away team's head coach, or null when unnamed
     * @param line the betting line, read by {@link #favoredBy} and
     *        {@link #impliedTotal}; null reads as {@link Line#NONE}
     * @param venue where it is played; null reads as {@link Venue#UNLISTED}
     */
    public record Game(String gameId, String season, int week, Instant kickoff, String home,
            String away, boolean finished, String homeQuarterback, String awayQuarterback,
            String homeCoach, String awayCoach, Line line, Venue venue) {

        public Game {
            line = line == null ? Line.NONE : line;
            venue = venue == null ? Venue.UNLISTED : venue;
        }

        /** Returns the quarterback who started for one side, empty when unnamed. */
        public Optional<String> quarterback(String team) {
            return Optional.ofNullable(team.equals(home) ? homeQuarterback : awayQuarterback);
        }

        /** Returns one side's head coach, empty when unnamed. */
        public Optional<String> coach(String team) {
            return Optional.ofNullable(team.equals(home) ? homeCoach : awayCoach);
        }

        public String opponent(String team) {
            return team.equals(home) ? away : home;
        }

        /** Returns whether the game is over or its listed kickoff has passed. */
        public boolean started(Instant now) {
            return finished || (kickoffListed() && !now.isBefore(kickoff));
        }

        /**
         * Returns the points one side is favored by, negative for an underdog;
         * empty with no spread.
         */
        public OptionalDouble favoredBy(String team) {
            return line.spread() == null ? OptionalDouble.empty()
                    : OptionalDouble.of(team.equals(home) ? line.spread() : -line.spread());
        }

        /**
         * Returns the points the betting line expects one side to score: half
         * the total, moved by half the spread toward the favorite. Empty
         * without both numbers.
         */
        public OptionalDouble impliedTotal(String team) {
            OptionalDouble favoredBy = favoredBy(team);
            return line.total() == null || favoredBy.isEmpty() ? OptionalDouble.empty()
                    : OptionalDouble.of((line.total() + favoredBy.getAsDouble()) / 2);
        }

        /**
         * Returns whether the schedule names a kickoff time. The feed reads a
         * game without one as midnight Eastern, when no game kicks off.
         */
        public boolean kickoffListed() {
            return !kickoff.atZone(ScheduleFeed.EASTERN).toLocalTime().equals(LocalTime.MIDNIGHT);
        }
    }

    /**
     * What betting markets expect of a game.
     *
     * @param spread the points the home team is favored by, negative when
     *        the away team is favored; null when no spread is posted
     * @param total the points both teams are expected to score between
     *        them; null when no total is posted
     */
    public record Line(Double spread, Double total) {

        public static final Line NONE = new Line(null, null);
    }

    /**
     * Where a game is played.
     *
     * @param stadiumId nflverse's id for the stadium, or null when unlisted
     * @param roof the roof on the day, such as "closed"; null when
     *        unlisted, as it is before a game under a roof that opens
     * @param neutral true when neither team is at home. nflverse often
     *        gives such a game the home team's own stadium id.
     */
    public record Venue(String stadiumId, String roof, boolean neutral) {

        public static final Venue UNLISTED = new Venue(null, null, false);
    }

    record Window(Instant start, Instant end) {
    }

    /**
     * How long after kickoff a game is taken to be over when the file
     * carries no result yet. A result arrives only with the file's next
     * republication, hours after a night game ends. A game played in
     * regulation runs a little over three hours; the extra covers a long
     * broadcast, so that a game still being played rarely reads as over.
     */
    private static final Duration GAME_LENGTH = Duration.ofMinutes(210);

    /** One week's games in kickoff order. */
    List<Game> games(String season, int week) {
        return rows.stream()
                .filter(game -> game.season().equals(season) && game.week() == week)
                .sorted(Comparator.comparing(Game::kickoff).thenComparing(Game::gameId))
                .toList();
    }

    /** Returns one week's games of the current season in kickoff order. */
    public List<Game> week(int week) {
        return games(season, week);
    }

    /** Returns one team's finished games of a season, oldest first. */
    public List<Game> playedBy(String season, String team) {
        return rows.stream()
                .filter(game -> game.season().equals(season) && game.finished()
                        && (game.home().equals(team) || game.away().equals(team)))
                .sorted(Comparator.comparingInt(Game::week))
                .toList();
    }

    /**
     * Returns whether the last game of a week has ended: every game of the
     * week has a result, or the week's last kickoff is a game's length
     * behind {@code now}.
     *
     * @return empty when the schedule cannot say: it lists no game for the
     *         week, or the last game has no result and no kickoff time yet
     */
    public Optional<Boolean> weekOver(String season, int week, Instant now) {
        List<Game> games = games(season, week);
        if (games.isEmpty()) {
            return Optional.empty();
        }
        if (games.stream().allMatch(Game::finished)) {
            return Optional.of(true);
        }
        Game last = games.getLast();
        return !last.kickoffListed() ? Optional.empty()
                : Optional.of(!now.isBefore(last.kickoff().plus(GAME_LENGTH)));
    }

    boolean anyFinal(String season) {
        return rows.stream().anyMatch(game -> game.season().equals(season) && game.finished());
    }

    /** The newest week every listed game of which is final; empty before week 1 is done. */
    public OptionalInt latestCompletedWeek(String season) {
        Map<Integer, Boolean> allFinal = rows.stream()
                .filter(game -> game.season().equals(season))
                .collect(Collectors.toMap(Game::week, Game::finished, Boolean::logicalAnd));
        return allFinal.entrySet().stream()
                .filter(Map.Entry::getValue)
                .mapToInt(Map.Entry::getKey)
                .max();
    }

    /**
     * The moment from which an undated snapshot, such as a depth chart,
     * counts for a week: the start of the day after the previous week's
     * last game day, or a week before the first kickoff when the schedule
     * lists no week before it. A chart dated after that is the one teams
     * set for this week's games.
     *
     * @param week a week the schedule lists games for, or the one after the last listed
     */
    Instant windowStart(String season, int week) {
        List<Game> previous = games(season, week - 1);
        if (previous.isEmpty()) {
            return games(season, week).getFirst().kickoff().minus(Duration.ofDays(7));
        }
        LocalDate lastGameDay = previous.getLast().kickoff()
                .atZone(ScheduleFeed.EASTERN).toLocalDate();
        return lastGameDay.plusDays(1).atStartOfDay(ScheduleFeed.EASTERN).toInstant();
    }

    Window window(String season, int week) {
        return new Window(windowStart(season, week), windowStart(season, week + 1));
    }
}
