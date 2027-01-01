package otto.recap;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One play and what it was worth to a fantasy team.
 *
 * @param yards how long it was, or 0 for a play with no yards
 * @param quarter 1 to 4, or 5 in overtime; null when nflverse left it out
 * @param secondsLeft the seconds left in the quarter; null when nflverse left it out
 * @param winProbability the NFL team's chance of winning before the snap, from 0
 *        to 1; null when nflverse left it out
 * @param credits what each of the fantasy team's players got from it
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ScoringPlay(String gameId, String playId, Type type, int yards, boolean touchdown,
        Integer quarter, Integer secondsLeft, Double winProbability, List<Credit> credits) {

    private static final double DECIDED = 0.05;

    /** What the player it is told through did. */
    public enum Type {
        CATCH,
        RUN,
        PASS,
        INTERCEPTION,
        INCOMPLETION,
        LOST_FUMBLE,
        TWO_POINT,
        RETURN,
        RECOVERY
    }

    /** @param passer true when he threw it */
    public record Credit(FantasyStarter starter, boolean passer, double points) {
    }

    public ScoringPlay {
        credits = List.copyOf(credits);
    }

    public double points() {
        return credits.stream().mapToDouble(Credit::points).sum();
    }

    /**
     * Returns whether the NFL game was already won or lost: one side had less than a
     * 5% chance.
     */
    public boolean afterTheGameWasDecided() {
        return winProbability != null
                && (winProbability < DECIDED || winProbability > 1 - DECIDED);
    }
}
