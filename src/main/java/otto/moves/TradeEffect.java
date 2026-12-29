package otto.moves;

import java.util.Optional;

/**
 * What an NFL trade did to a player's work and points this season.
 *
 * @param before his games for the team that traded him
 * @param after his games for the team that got him
 */
record TradeEffect(String player, String from, String to, Workload before, Workload after) {

    static final int FEWEST_COMPARABLE_GAMES = 3;

    /** After this many games there, how he does is no longer news. */
    private static final int NEWS_GAMES = 8;

    private static final double CLEARLY_MORE = 1.25;
    private static final double CLEARLY_LESS = 0.75;

    /** The targets and carries in a game that make a player worth starting. */
    private static final double STARTERS_WORK_BACK = 10;
    private static final double STARTERS_WORK_RECEIVER = 5;

    enum FirstGame {
        MORE_WORK, SAME_WORK, LESS_WORK, TOO_LITTLE_WORK;

        boolean good() {
            return this == MORE_WORK || this == SAME_WORK;
        }
    }

    boolean comparable() {
        return before.count() >= FEWEST_COMPARABLE_GAMES;
    }

    Optional<FirstGame> firstGameVerdict() {
        if (!comparable() || after.count() != 1) {
            return Optional.empty();
        }
        double work = after.latest().work();
        double usual = before.perGame().work();
        if (work < usual * CLEARLY_LESS) {
            return Optional.of(FirstGame.LESS_WORK);
        }
        if (work < (before.runningBack() ? STARTERS_WORK_BACK : STARTERS_WORK_RECEIVER)) {
            return Optional.of(FirstGame.TOO_LITTLE_WORK);
        }
        return Optional.of(work > usual * CLEARLY_MORE ? FirstGame.MORE_WORK : FirstGame.SAME_WORK);
    }

    boolean newsworthyChange() {
        if (!comparable() || after.count() < FEWEST_COMPARABLE_GAMES
                || after.count() > NEWS_GAMES) {
            return false;
        }
        double workBefore = before.perGame().work();
        double workAfter = after.perGame().work();
        return helped() && workAfter >= workBefore || hurt() && workAfter <= workBefore;
    }

    boolean helped() {
        return pointsAfterOverBefore() >= CLEARLY_MORE;
    }

    boolean hurt() {
        return pointsAfterOverBefore() <= CLEARLY_LESS;
    }

    double pointsAfterOverBefore() {
        double usual = before.perGame().points();
        return usual <= 0 ? 1 : after.perGame().points() / usual;
    }
}
