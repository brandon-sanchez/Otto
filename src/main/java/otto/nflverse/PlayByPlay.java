package otto.nflverse;

import java.time.Instant;
import java.util.List;
import java.util.OptionalInt;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * nflverse's regular-season play-by-play, trimmed to what Otto reads: every
 * target and carry, one row per play and player; every dropback, one row per
 * pass play or scramble; each offense's passing in a neutral game script, one
 * row per game; the other ways a player gains or loses fantasy points; and the
 * touchdowns a penalty took back. Kneels and spikes are left out, and so is every
 * other play a penalty wiped out.
 *
 * @param priorSeasonFinal true when the current season has no played week yet,
 *        so these rows are last season's final record
 * @param rows every target and carry
 * @param dropbacks every pass play, targeted or not, sacks included, and every
 *        scramble
 * @param neutralPlays an offense with no neutral play in a game has no row for
 *        it
 * @param extras empty on a copy stored before Otto kept them
 * @param wipedTouchdowns empty on a copy stored before Otto kept them
 */
public record PlayByPlay(
        String season,
        boolean priorSeasonFinal,
        Instant assetUpdatedAt,
        Instant checkedAt,
        Coverage coverage,
        List<Opportunity> rows,
        List<Dropback> dropbacks,
        List<NeutralPlays> neutralPlays,
        List<Extra> extras,
        List<WipedTouchdown> wipedTouchdowns) implements NflverseFeed {

    /** The yard line, measured from the goal, inside which a play is in the red zone. */
    public static final int RED_ZONE = 20;

    /** The lowest win probability at which a game script is neutral. */
    public static final double NEUTRAL_MIN_WIN_PROBABILITY = 0.20;

    /** The highest win probability at which a game script is neutral. */
    public static final double NEUTRAL_MAX_WIN_PROBABILITY = 0.80;

    /** The seconds left in a half that make up the two-minute drill, which is never neutral. */
    public static final int TWO_MINUTE_DRILL_SECONDS = 120;

    public PlayByPlay {
        rows = List.copyOf(rows);
        dropbacks = dropbacks == null ? List.of() : List.copyOf(dropbacks);
        neutralPlays = neutralPlays == null ? List.of() : List.copyOf(neutralPlays);
        extras = extras == null ? List.of() : List.copyOf(extras);
        wipedTouchdowns = wipedTouchdowns == null ? List.of() : List.copyOf(wipedTouchdowns);
    }

    /** Returns the latest week with a pass play; empty when none is held. */
    public OptionalInt latestWeek() {
        return dropbacks.stream().mapToInt(Dropback::week).max();
    }

    public sealed interface Row permits Play, NeutralPlays, Extra, WipedTouchdown {

        String gameId();

        int week();
    }

    /** A row about a single play, which FTN's charting can be matched to. */
    public sealed interface Play extends Row permits Opportunity, Dropback {

        String playId();
    }

    /** What a player was given on one play. */
    public enum Kind {
        TARGET,
        CARRY
    }

    public enum RunSide {
        LEFT,
        MIDDLE,
        RIGHT
    }

    /**
     * One player's target or carry on one play.
     *
     * @param playId nflverse's play id, unique within a game and shared
     *        with FTN's charting of the same play
     * @param team the offence, in Sleeper's codes
     * @param defense the defence, in Sleeper's codes
     * @param gsisId the targeted receiver or the ball carrier
     * @param yardline100 yards from the goal line at the snap, 1 to 99
     * @param airYards how far past the line the ball travelled, or null
     *        on a carry or when the file left it out
     * @param down 1 to 4, or null when the file names none
     * @param halfSecondsRemaining the seconds left in the half or in
     *        overtime at the snap, or null when the file left it out
     * @param yards what he gained by catching or running the ball, or
     *        null when he caught nothing or the file left it out
     * @param side where a carry went, or null on a target or when the
     *        file left it out
     * @param yardsOverExpectedAfterCatch the yards he gained after the catch
     *        less what nflverse expected there; null on a carry, on a pass he
     *        didn't catch and when the file left it out
     * @param quarter 1 to 4, or 5 in overtime; null on a target he didn't catch
     *        and on a copy stored before Otto kept it
     * @param winProbability his team's chance of winning before the snap, from 0
     *        to 1; null when {@code quarter} is or the file left it out
     * @param touchdown true when he scored on it, otherwise null
     * @param firstDown true when it gained a first down, otherwise null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Opportunity(String gameId, String playId, int week, String team,
            String defense, Kind kind, String gsisId, int yardline100, Integer airYards,
            Integer down, Integer halfSecondsRemaining, Integer yards, RunSide side,
            Double yardsOverExpectedAfterCatch, Integer quarter, Double winProbability,
            Boolean touchdown, Boolean firstDown)
            implements Play {

        /** Returns true when the play started at or inside the opponent's 20. */
        public boolean redZone() {
            return yardline100 <= RED_ZONE;
        }

        /** Returns true for a target thrown at least as far as the goal line. */
        public boolean endZoneTarget() {
            return kind == Kind.TARGET && airYards != null && airYards >= yardline100;
        }
    }

    /**
     * One play on which the quarterback dropped back: a pass attempt,
     * targeted or not, a sack, or a scramble. The play-by-play writes a
     * scramble as a run, and FTN charts its pass rush like any dropback.
     *
     * @param playId as {@link Opportunity#playId}
     * @param offense the offence, in Sleeper's codes
     * @param defense the defence, in Sleeper's codes
     * @param passerId the quarterback's gsis id, or null when the file names none
     * @param scramble true when he ran instead of throwing or being sacked
     * @param epa the expected points the play added, as nflverse credits
     *        them to the quarterback, or null when the file left it out
     * @param completionOverExpected 100 times the catch, 1 or 0, less the
     *        chance nflverse gave the throw of being caught; null when it
     *        gave none, as for a sack, a scramble or a throwaway
     * @param sack true when he was sacked; null on a stored copy that
     *        does not say
     * @param hit true when he was hit, which most sacks are too; null on
     *        a stored copy that does not say
     */
    public record Dropback(String gameId, String playId, int week, String offense,
            String defense, String passerId, boolean scramble, Double epa,
            Double completionOverExpected, Boolean sack, Boolean hit) implements Play {
    }

    /**
     * One offense's passes and runs in one game while its script was neutral:
     * its win probability was from {@value #NEUTRAL_MIN_WIN_PROBABILITY} to
     * {@value #NEUTRAL_MAX_WIN_PROBABILITY} and more than
     * {@value #TWO_MINUTE_DRILL_SECONDS} seconds were left in the half. Every
     * down counts, because the expected pass rate already accounts for the down
     * and distance.
     *
     * @param team the offense, in Sleeper's codes
     * @param plays its passes and runs
     * @param passes the plays called as passes, sacks and scrambles included
     * @param expectedPasses the sum over the plays of the chance nflverse gave
     *        each of being a pass
     */
    public record NeutralPlays(String gameId, int week, String team, int plays, int passes,
            double expectedPasses) implements Row {
    }

    /** A way to gain or lose fantasy points that isn't a catch or a carry. */
    public enum ExtraKind {
        INTERCEPTION,
        LOST_FUMBLE,
        TWO_POINT_PASS,
        TWO_POINT_CATCH,
        TWO_POINT_RUN,
        /** The yards after a teammate caught the pass and tossed him the ball. */
        LATERAL_CATCH,
        /** The yards after a teammate ran with the ball and tossed it to him. */
        LATERAL_RUN,
        /** A kickoff or punt he ran back for a touchdown. */
        RETURN_TOUCHDOWN,
        /** A teammate's fumble he recovered for a touchdown. */
        RECOVERY_TOUCHDOWN
    }

    /**
     * What one player gained or lost on a play outside its catch or carry.
     *
     * @param team his team, in Sleeper's codes
     * @param yards what he gained on a lateral, otherwise null
     * @param touchdown true when he scored on a lateral, otherwise null
     * @param secondsRemaining the seconds left in the half or in overtime
     * @param winProbability his team's chance of winning before the snap
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Extra(String gameId, String playId, int week, String team, ExtraKind kind,
            String gsisId, Integer yards, Boolean touchdown, Integer quarter,
            Integer secondsRemaining, Double winProbability) implements Row {
    }

    /**
     * A touchdown the scoring team's own penalty took back.
     *
     * @param team the team that scored, in Sleeper's codes
     * @param kind whether it was caught or run in
     * @param passerId who threw it; null on a run
     * @param gsisId who scored it
     * @param yards how long it was
     * @param keptYards the yards that still counted, from the snap to the foul;
     *        null when none of the play did
     * @param keptFirstDown true when those yards gained a first down
     * @param scoredLater true when the same player ran, caught or threw for a
     *        touchdown later on the same drive, so the penalty cost him little
     * @param passerScoredLater the same for {@code passerId}
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record WipedTouchdown(String gameId, String playId, int week, String team, Kind kind,
            String passerId, String gsisId, int yards, Integer keptYards,
            boolean keptFirstDown, boolean scoredLater, boolean passerScoredLater) implements Row {
    }
}
