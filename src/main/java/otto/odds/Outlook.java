package otto.odds;

import java.util.Optional;

/** What Otto can say about whether a team makes the playoffs. */
public sealed interface Outlook {

    /**
     * The league hasn't drafted.
     *
     * @param untried why it gets no odds after the draft either, when it won't
     */
    record NotDrafted(Optional<Untried> untried) implements Outlook {
    }

    /** The league plays its first games in a later week than the NFL does, and hasn't yet. */
    record NotStarted(int firstWeek) implements Outlook {
    }

    /**
     * The regular season is over, so nothing is left to give odds on.
     *
     * @param standingsDecide false in a league with divisions, whose
     *        winners can get in on a worse record
     */
    record SeasonOver(Standing standing, PlayoffRun run, boolean standingsDecide)
            implements Outlook {
    }

    /** The league has a playoff spot for every team. */
    record EveryoneMakesIt(int teams) implements Outlook {
    }

    /** The spot is certain, whatever happens in the games left. */
    record Clinched(Standing standing) implements Outlook {
    }

    /** No result left can get the team in. */
    record Eliminated(Standing standing) implements Outlook {
    }

    /** Fewer weeks are played than the odds were ever tested from. */
    record TooEarly(Standing standing, int weeksPlayed) implements Outlook {
    }

    /** The odds were never tested on leagues like this one. */
    record Untested(Untried why, Standing standing) implements Outlook {
    }

    /** Sleeper hasn't counted the last week's games in the standings yet. */
    record AwaitingScores(int week) implements Outlook {
    }

    /** A source the odds need didn't answer. */
    record MissingData(Optional<Standing> standing) implements Outlook {
    }

    /**
     * The odds.
     *
     * @param timesIn how many of the {@code runs} the team made it in
     * @param bigGame the one game that matters clearly more than the rest,
     *        when there is one
     * @param weekUnderway whether this week's games have started, which
     *        the odds don't count until they are all played
     */
    record Odds(Chance chance, int timesIn, int runs, Optional<BigGame> bigGame,
            Standing standing, boolean weekUnderway) implements Outlook {
    }

    /**
     * One of the team's games left.
     *
     * @param weeksAway 0 when it is played in the current NFL week
     * @param ifWon the team's chance over the runs it wins this game in
     */
    record BigGame(int week, int weeksAway, String opponent, Chance ifWon, Chance ifLost) {
    }

    /** What sets a league apart from the ones the odds were tested on. */
    enum Untried {
        DIVISIONS, BEST_BALL, MEDIAN_GAMES, ODD_TEAMS, LATE_START, UNKNOWN_SLOTS,
        CHANGED_RESULTS
    }
}
