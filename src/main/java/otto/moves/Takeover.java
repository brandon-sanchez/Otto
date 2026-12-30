package otto.moves;

import otto.directory.DirectoryPlayer;

/**
 * A player on the user's roster whose work went to someone his NFL team
 * signed.
 *
 * @param season the season the team signed the new player in
 * @param before the user's player's games before the new one's first
 * @param since his games from then on
 * @param newcomers the new player's games for the team
 */
record Takeover(String playerId, String name, String team, String season,
        DirectoryPlayer newcomer, Workload before, Workload since, Workload newcomers) {

    private static final int FEWEST_GAMES_BEFORE = 3;
    private static final int FEWEST_NEWCOMER_GAMES = 2;

    /** With fewer, he may only have been hurt. */
    private static final int FEWEST_GAMES_SINCE = 2;

    /** He keeps no more than this share of his old work. */
    private static final double WORK_KEPT = 0.6;

    /** The targets and carries a game that count as a role to lose, and as one worth adding. */
    private static final double ROLE_BACK = 5;
    private static final double ROLE_RECEIVER = 3;
    static final double WORTH_ADDING_BACK = 10;
    static final double WORTH_ADDING_RECEIVER = 6;

    boolean complete() {
        double had = before.perGame().work();
        double has = since.perGame().work();
        double newcomerHas = newcomers.perGame().work();
        return before.count() >= FEWEST_GAMES_BEFORE
                && newcomers.count() >= FEWEST_NEWCOMER_GAMES
                && since.count() >= FEWEST_GAMES_SINCE
                && had >= (runningBack() ? ROLE_BACK : ROLE_RECEIVER)
                && has <= had * WORK_KEPT
                && newcomerHas > has
                && newcomerHas >= (runningBack() ? WORTH_ADDING_BACK : WORTH_ADDING_RECEIVER);
    }

    boolean runningBack() {
        return before.runningBack();
    }
}
