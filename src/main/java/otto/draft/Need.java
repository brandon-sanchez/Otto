package otto.draft;

import java.util.List;
import java.util.Optional;

/** A position the user should look at in a draft, and what says so. */
record Need(String position, Reason reason) {

    sealed interface Reason {

        record Aging(List<Held> best) implements Reason {
        }

        /**
         * His players there are worth less in trades than most teams'.
         *
         * @param worse how many teams have even less
         */
        record Thin(List<Held> best, int worse) implements Reason {
        }

        /**
         * He can't fill his starting spots there yet.
         *
         * @param have the names of the players he has so far
         * @param open how many starting spots a player there could fill
         */
        record Unfilled(List<String> have, int open) implements Reason {
        }

        /** The user asked about the position, and his roster doesn't call for it. */
        record Wanted() implements Reason {
        }
    }

    /** One of his players, with his age in whole years when it is known. */
    record Held(String name, Optional<Integer> age) {
    }

    boolean onlyWanted() {
        return reason instanceof Reason.Wanted;
    }
}
