package otto.injuries;

import java.util.Arrays;
import java.util.List;

import otto.nflverse.InjuryReports.Practice;

/**
 * How often Questionable quarterbacks, running backs, receivers and tight
 * ends played, by their last practice of the week and by how much they had
 * scored. Counted from nflverse's injury reports and snap counts for the
 * 2023 to 2025 regular seasons and the first 16 weeks of 2026. A player
 * who took any snap played.
 */
enum PlayOdds {

    REGULAR_FULL(true, Practice.FULL, 72, 75, "more than 9 times out of 10"),
    REGULAR_LIMITED(true, Practice.LIMITED, 218, 320, "about 7 times out of 10"),
    REGULAR_NONE(true, Practice.DID_NOT_PRACTICE, 50, 86, "about 6 times out of 10"),
    FRINGE_FULL(false, Practice.FULL, 167, 222, "about 3 times out of 4"),
    FRINGE_LIMITED(false, Practice.LIMITED, 315, 502, "about 6 times out of 10"),
    FRINGE_NONE(false, Practice.DID_NOT_PRACTICE, 62, 138, "a little under half the time");

    /** The full-PPR points a game, before that week, that make a player a regular. */
    static final double REGULAR_POINTS = 10;

    private static final double ALMOST_CERTAIN = 0.9;
    private static final double LIKELY = 0.65;

    private final boolean regular;
    private final Practice practice;
    private final int played;
    private final int listed;
    private final String howOften;

    PlayOdds(boolean regular, Practice practice, int played, int listed, String howOften) {
        this.regular = regular;
        this.practice = practice;
        this.played = played;
        this.listed = listed;
        this.howOften = howOften;
    }

    enum Verdict {
        ALMOST_CERTAIN, LIKELY, UNSURE
    }

    static PlayOdds of(Practice practice, double pointsPerGame) {
        boolean regular = pointsPerGame >= REGULAR_POINTS;
        return Arrays.stream(values())
                .filter(odds -> odds.regular == regular && odds.practice == practice)
                .findFirst().orElseThrow();
    }

    static List<PlayOdds> regulars() {
        return Arrays.stream(values()).filter(PlayOdds::regular).toList();
    }

    Verdict verdict() {
        double share = (double) played / listed;
        return share >= ALMOST_CERTAIN ? Verdict.ALMOST_CERTAIN
                : share >= LIKELY ? Verdict.LIKELY : Verdict.UNSURE;
    }

    boolean regular() {
        return regular;
    }

    Practice practice() {
        return practice;
    }

    int played() {
        return played;
    }

    int listed() {
        return listed;
    }

    String howOften() {
        return howOften;
    }
}
