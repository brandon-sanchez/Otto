package otto.injuries;

import java.util.Optional;

/**
 * What Otto knows about whether a Questionable player plays this week.
 *
 * @param injury how a message names his injury, such as "a rib injury";
 *        empty when nobody lists it
 * @param chance how often players like him have played, or why Otto can't say
 */
record Doubt(String playerId, String player, String team, Optional<String> injury,
        Chance chance) {

    sealed interface Chance {

        record Known(PlayOdds odds) implements Chance {
        }

        record NoFinalReport() implements Chance {
        }

        /** The report says too little, or he hasn't played enough this season to compare. */
        record TooLittleToGoOn() implements Chance {
        }
    }

    boolean almostCertain() {
        return chance instanceof Chance.Known known
                && known.odds().verdict() == PlayOdds.Verdict.ALMOST_CERTAIN;
    }

    /** Whether his team's final report is out and leaves real doubt. */
    boolean worthABackup() {
        return !almostCertain() && !(chance instanceof Chance.NoFinalReport);
    }
}
