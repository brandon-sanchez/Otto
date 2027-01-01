package otto.injuries;

import java.time.LocalDate;
import java.util.Optional;
import java.util.OptionalDouble;

import otto.research.ReturnTimeline.Cited;

/**
 * What Otto knows about a player who can't play this week.
 *
 * @param injury how a message names his injury; empty when nobody lists it
 * @param pointsPerGame his full-PPR average this season; empty when he hasn't played
 * @param timing whether he can be back before the user's season ends
 */
record Sidelined(String playerId, String player, Optional<String> injury, Return expected,
        OptionalDouble pointsPerGame, Timing timing) {

    enum Timing {
        IN_TIME, MAYBE_TOO_LATE, TOO_LATE
    }

    /** When he may be back, from the best source Otto has: a report, then a rule, then history. */
    sealed interface Return {

        record SeasonOver(Cited source) implements Return {
        }

        record WeeksOut(int fewest, int most, Cited source) implements Return {
        }

        /** A story's range, with its short end moved up to when the reserve rule lets him play. */
        record WeeksOnReserve(int fewest, int most, Cited source, LocalDate since)
                implements Return {
        }

        record DueBack(int week, Cited source) implements Return {
        }

        record NoTimetable(Cited source) implements Return {
        }

        /** The date a story gave has passed and he is still out. */
        record Overdue(Cited source) implements Return {
        }

        /** He went on injured reserve too late to play again in the regular season. */
        record ReservedForTheYear(LocalDate since) implements Return {
        }

        /** The rules keep him on injured reserve until a later week. */
        record ReservedUntil(LocalDate since, int week) implements Return {
        }

        /** The rules have let him come back since an earlier week, and he hasn't. */
        record FreeToReturn(LocalDate since, int week) implements Return {
        }

        /** He is on injured reserve, and Otto has no record of when he went on it. */
        record Reserved() implements Return {
        }

        /**
         * No story says, and enough players have had this injury to compare.
         *
         * @param missed the games he has already missed with it
         */
        record Typical(TypicalAbsence absence, int missed) implements Return {

            boolean longerThanUsual() {
                return missed >= absence.games();
            }
        }

        /** Nothing Otto has says when. */
        record Unknown() implements Return {
        }
    }

    boolean noGamesLeft() {
        return timing == Timing.TOO_LATE;
    }

    /** Whether he scored enough before he got hurt to be worth a wait. */
    boolean worthTheWait() {
        return pointsPerGame.isPresent()
                && pointsPerGame.getAsDouble() >= TypicalAbsence.REGULAR_POINTS;
    }
}
