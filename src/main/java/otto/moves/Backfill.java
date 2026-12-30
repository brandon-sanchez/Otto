package otto.moves;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

import otto.lineup.Slot;

/**
 * Who took a player's work in his team's latest game after he went on
 * injured reserve, and what the user should do about it.
 *
 * @param outForSeason whether his team has too few games left for him to
 *        come back in the regular season
 * @param pickup the free agent worth adding
 * @param other the busiest other teammate with a real share of the work,
 *        empty when nobody had one
 * @param lastWeek whether that game was in the week before this one
 * @param projected the free agent's points this week
 * @param rival the user's own player the free agent was weighed against,
 *        empty when he has nobody to compare
 */
record Backfill(String hurt, String team, boolean outForSeason, String position, Teammate pickup,
        Optional<Teammate> other, int week, boolean lastWeek, double projected,
        Optional<Rival> rival, ThisWeek thisWeek) {

    boolean runningBack() {
        return "RB".equals(position);
    }

    /** @param recent his points in his last few games, oldest first */
    record Rival(String player, String position, double projected, List<Double> recent) {

        private static final double GOOD_GAME = 12;

        boolean goodLately() {
            return !"QB".equals(position)
                    && recent.stream().filter(points -> points >= GOOD_GAME).count() >= 2;
        }

        /** Returns his average over his recent games, empty when he has had fewer than two. */
        OptionalDouble recentAverage() {
            return recent.size() < 2 ? OptionalDouble.empty()
                    : recent.stream().mapToDouble(Double::doubleValue).average();
        }
    }

    record Teammate(String player, Workload.Line line) {
    }

    sealed interface ThisWeek {

        record StartPickup(Spot spot) implements ThisWeek {
        }

        record StartPickupOver(String starter) implements ThisWeek {
        }

        /**
         * The user's own bench player starts while the free agent waits.
         *
         * @param slot the slot he plays in
         * @param moved the starter who changes slots to make it fit
         * @param open the slot that had nobody able to play
         */
        record StartBenchPlayer(Rival player, Slot slot, Optional<Moved> moved, Spot open)
                implements ThisWeek {
        }

        record Moved(String starter, Slot to) {
        }

        /** @param occupant who holds it but can't play, absent when it is empty */
        record Spot(Optional<String> occupant, Slot slot) {
        }

        record HoldPickup() implements ThisWeek {
        }
    }
}
