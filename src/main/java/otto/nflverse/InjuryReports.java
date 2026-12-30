package otto.nflverse;

import java.time.Instant;
import java.util.List;

/**
 * This season's weekly injury reports for quarterbacks, running backs,
 * receivers and tight ends, as nflverse collects them. The file grows about
 * once a day, so a team's own site can be hours ahead of it.
 *
 * @param assetUpdatedAt the release timestamp this copy was taken at
 * @param checkedAt when the hourly timestamp check last ran
 * @param coverage which units the rows hold and when each last changed
 */
public record InjuryReports(
        String season,
        Instant assetUpdatedAt,
        Instant checkedAt,
        Coverage coverage,
        List<Listing> rows) implements NflverseFeed {

    /** How much a player practiced on the last day his team reported. */
    public enum Practice {
        FULL,
        LIMITED,
        DID_NOT_PRACTICE
    }

    /** What the team's final report of the week says about his game. */
    public enum GameStatus {
        QUESTIONABLE,
        DOUBTFUL,
        OUT
    }

    /**
     * One player on his team's report for one regular-season week.
     *
     * @param team his team, in Sleeper's codes
     * @param injury the injury as the team lists it, such as "Knee"; null
     *        when it lists none or he only rested
     * @param practice null when the file doesn't say
     * @param status null until the team rules on the game, and for a player
     *        it expects to play
     */
    public record Listing(int week, String gsisId, String team, String injury,
            Practice practice, GameStatus status) {
    }
}
