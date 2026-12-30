package otto.injuries;

import java.util.Arrays;
import java.util.Optional;

/**
 * How long players were out once their team ruled them out, by injury.
 * Counted from nflverse's injury reports and snap counts for the 2023 to
 * 2025 regular seasons and the first 16 weeks of 2026, over players who
 * averaged at least {@link #REGULAR_POINTS} full-PPR points a game before
 * it. An injury with fewer than 20 cases isn't here.
 */
enum TypicalAbsence {

    ANKLE("ankle", 2, "about two games", "about 2 out of 3"),
    CONCUSSION("concussion", 1, "about one game", "about 8 out of 10"),
    KNEE("knee", 3, "about three games", "about 6 out of 10"),
    HAMSTRING("hamstring", 2, "about two games", "more than 8 out of 10"),
    SHOULDER("shoulder", 2, "one or two games", "about 3 out of 4");

    /** The full-PPR points a game that made a player worth counting. */
    static final double REGULAR_POINTS = 8;

    private final String bodyPart;
    private final int games;
    private final String missed;
    private final String cameBack;

    TypicalAbsence(String bodyPart, int games, String missed, String cameBack) {
        this.bodyPart = bodyPart;
        this.games = games;
        this.missed = missed;
        this.cameBack = cameBack;
    }

    static Optional<TypicalAbsence> of(String bodyPart) {
        return Arrays.stream(values()).filter(each -> each.bodyPart.equals(bodyPart)).findFirst();
    }

    int games() {
        return games;
    }

    String missed() {
        return missed;
    }

    String cameBack() {
        return cameBack;
    }
}
