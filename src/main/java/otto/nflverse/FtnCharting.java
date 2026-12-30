package otto.nflverse;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;

/**
 * FTN's charting of each game: when it was charted, which read every thrown
 * pass went to, how many blitzed on every dropback, and how both sides lined up
 * on every play from scrimmage. FTN stamps every play with the moment it pulled
 * the game, and re-pulls old games in bulk, so the stamp says when a game's
 * charting was last published and not that anything in it changed.
 *
 * @param assetUpdatedAt the release timestamp this copy was taken at
 * @param checkedAt when the hourly timestamp check last ran
 * @param coverage one unit per charted game, published at its date_pulled
 * @param reads every charted play FTN gave a read code; a play with no throw is
 *        absent. Joined to {@link PlayByPlay} on game and play id, a read says
 *        who the quarterback was looking at.
 * @param dropbacks every charted dropback: a pass, sack or scramble, with
 *        penalty-nullified and postseason plays included, since FTN charts
 *        those too.
 * @param games how each charted game's plays looked; empty on a stored copy
 *        that does not hold them
 * @param throwsByGame which passes in each charted game could be caught; empty on
 *        a stored copy that does not hold them
 */
public record FtnCharting(
        String season,
        Instant assetUpdatedAt,
        Instant checkedAt,
        Coverage coverage,
        List<Read> reads,
        List<Dropback> dropbacks,
        List<Game> games,
        List<Throws> throwsByGame) implements NflverseFeed {

    static final String FIRST_READ = "1";

    public FtnCharting {
        dropbacks = dropbacks == null ? List.of() : List.copyOf(dropbacks);
        games = games == null ? List.of() : List.copyOf(games);
        throwsByGame = throwsByGame == null ? List.of() : List.copyOf(throwsByGame);
    }

    /**
     * What the reader keeps of one charted play.
     *
     * @param readThrown FTN's {@code read_thrown} code, or null when blank
     * @param blitzers FTN's {@code n_blitzers}, or null when blank
     */
    public record Play(String gameId, int week, Instant datePulled, String readThrown,
            Integer blitzers, Snap snap, Ball ball) {
    }

    /**
     * FTN's judgment of one pass. All three are false on a play without one,
     * and on every play of a game FTN has listed but not charted.
     *
     * @param contested true when a defender was close enough to challenge the catch
     */
    public record Ball(boolean catchable, boolean dropped, boolean contested) {
    }

    /** Where the quarterback lined up for the snap. */
    public enum Formation {
        SHOTGUN,
        UNDER_CENTER,
        PISTOL
    }

    /** One game's plays from scrimmage, in the file's order. */
    public record Game(String gameId, List<Snap> snaps) {

        public Game {
            snaps = List.copyOf(snaps);
        }
    }

    /**
     * One game's passes by what FTN judged of them, as play ids in the file's
     * order. A pass in none of the lists was not catchable, or its game isn't
     * charted yet: FTN lists such a game with every pass unjudged, so ask
     * {@link PlayerUsage.Passes} and not this for what a player had to work with.
     */
    public record Throws(String gameId, List<String> catchable, List<String> dropped,
            List<String> contested) {

        public Throws {
            catchable = List.copyOf(catchable);
            dropped = List.copyOf(dropped);
            contested = List.copyOf(contested);
        }
    }

    /**
     * How both sides lined up on one play and what the offense ran.
     * Stored as an array, because a season holds about 36,000 of them.
     *
     * @param formation null when FTN did not chart one
     * @param box the defenders FTN counted in the box, or null when it
     *        did not count them
     * @param motion true when a player moved before or at the snap
     * @param rpo true for a run-pass option, whichever the quarterback chose
     * @param passRushers FTN's {@code n_pass_rushers}, 0 on a run; null when blank
     * @param quarterbackFaultSack true for a sack FTN puts on the
     *        quarterback and not his line
     */
    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    public record Snap(String playId, Formation formation, Integer box, boolean motion,
            boolean playAction, boolean rpo, boolean screen, boolean noHuddle,
            Integer passRushers, boolean quarterbackFaultSack) {

        /** The defenders in the box that make it loaded. */
        public static final int LOADED_BOX = 8;

        /** Returns true only when FTN counted the box and it is loaded. */
        public boolean loadedBox() {
            return box != null && box >= LOADED_BOX;
        }
    }

    /**
     * One charted dropback and how many defenders blitzed on it.
     *
     * @param blitzers FTN's {@code n_blitzers}, the defenders it charted
     *        as blitzing; 0 on a dropback without a blitz
     */
    public record Dropback(String gameId, String playId, int blitzers) {

        /** Returns true when at least one defender blitzed. */
        public boolean blitzed() {
            return blitzers >= 1;
        }
    }

    /**
     * Which read one thrown pass went to.
     *
     * @param code FTN's {@code read_thrown}: "1", "2" and so on for the
     *        read the ball went to, "CHK" for a checkdown, "DES" for a
     *        designed throw such as a screen, "SD" for a scramble drill
     */
    public record Read(String gameId, String playId, String code) {

        /**
         * Returns true when the ball went to the quarterback's first read.
         * FTN's data dictionary describes the codes differently; the data
         * itself puts 1 on the first read, and this follows the data.
         */
        public boolean firstRead() {
            return FIRST_READ.equals(code);
        }
    }
}
