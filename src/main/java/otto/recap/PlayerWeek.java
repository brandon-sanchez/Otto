package otto.recap;

import java.util.OptionalDouble;
import java.util.OptionalInt;

import otto.directory.PlayerHealth;
import otto.matchup.Position;

/**
 * One player's played week, and what the user can still do about him.
 *
 * @param gsisId his id in nflverse's files
 * @param justPlayed true while FTN may still be charting the game
 * @param points what he scored in the user's league; empty when no source holds it
 * @param finish where that ranks at his position that week, 1 for the most points;
 *        empty until every game that week is over
 * @param worthStarting true when his score was among the ones a league this size
 *        starts at his position that week, counting whoever has played so far
 * @param usual his average in his other games this season; empty before he has any
 * @param teams how many teams the league has; empty when it isn't known
 */
public record PlayerWeek(String gsisId, String player, Position position, PlayerHealth health,
        Place place, int week, boolean justPlayed, OptionalDouble points, OptionalInt finish,
        boolean worthStarting, OptionalDouble usual, OptionalInt teams) {

    /** Where he is on the user's team today. */
    public enum Place {
        STARTING,
        ON_BENCH,
        NOT_ON_TEAM
    }
}
