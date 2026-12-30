package otto.nflverse;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * This season's trades, signings and injured-reserve placements, from the NFL's
 * daily transaction list. The file gives each move a date and no time.
 * It covers every position and names none, so a reader joins a move to a
 * player by his gsis id.
 *
 * @param assetUpdatedAt the release timestamp this copy was taken at
 * @param checkedAt when the hourly timestamp check last ran
 * @param coverage which units the rows hold and when each last changed
 */
public record Transactions(
        String season,
        Instant assetUpdatedAt,
        Instant checkedAt,
        Coverage coverage,
        List<Move> rows) implements NflverseFeed {

    /** The kinds of move Otto keeps. */
    public enum Kind {
        TRADED,
        SIGNED,
        INJURED_RESERVE
    }

    /**
     * One player's move, team codes in Sleeper's vocabulary.
     *
     * @param date the day the NFL lists it under
     * @param from the team he left, or the team he is on when only his
     *        roster status changed; empty for a signing, because he had
     *        no team or the list may leave it out
     * @param to the team he joined, or that same team
     */
    public record Move(String gsisId, LocalDate date, Kind kind, String from, String to) {
    }
}
