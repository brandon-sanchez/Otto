package otto.dynasty;

import java.util.Map;

/**
 * A good player out for the season, in a dynasty league where the user is
 * rebuilding.
 *
 * @param lastWeek the last NFL week he played, 0 when he hasn't played
 */
record HurtPlayer(ContractOutlook outlook, SeasonInjury injury, int age, int value,
        int lastWeek) {

    /** The oldest a back or receiver usually keeps his trade value through a lost season. */
    private static final int OLDEST_TO_HOLD_VALUE = 25;

    /** A player last seen by this week has about nine months to heal before the next season. */
    private static final int LAST_WEEK_TO_BE_READY = 11;

    /** How many at his position, by dynasty value in the league, are worth waiting a year for. */
    private static final Map<String, Integer> LOWEST_RANK_WORTH_WAITING_FOR =
            Map.of("RB", 24, "WR", 36);

    static boolean worthWaitingFor(String position, int rank) {
        return rank <= LOWEST_RANK_WORTH_WAITING_FOR.getOrDefault(position, 0);
    }

    boolean young() {
        return age <= OLDEST_TO_HOLD_VALUE;
    }

    boolean back() {
        return "RB".equals(outlook.player().position());
    }

    /** Returns true when he loses most of a year, which a late injury takes only with a tear. */
    boolean longAbsence() {
        return injury.torn().isPresent() || hurtEarly();
    }

    boolean readyForNextSeason() {
        return hurtEarly() || outlook.news().healthy().isPresent();
    }

    private boolean hurtEarly() {
        return lastWeek <= LAST_WEEK_TO_BE_READY;
    }
}
