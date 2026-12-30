package otto.injuries;

import java.util.List;

import otto.nflverse.InjuryReports.Practice;

/**
 * How often Questionable players who average at least ten full-PPR points a
 * game have played, as evidence writes it.
 */
public final class PlayRates {

    /** Whom the rates were counted over. */
    public static final String AMONG = "players who average 10 or more points, 2023 to 2026";

    private PlayRates() {
    }

    /** Returns the share who played, whatever they practiced, such as "71%". */
    public static String overall() {
        return percent(PlayOdds.regulars());
    }

    /** Returns the share who played after a full, a limited and no practice. */
    public static String byPractice() {
        return "%s after a full practice, %s after a limited one, %s after none".formatted(
                after(Practice.FULL), after(Practice.LIMITED), after(Practice.DID_NOT_PRACTICE));
    }

    private static String after(Practice practice) {
        return percent(List.of(PlayOdds.of(practice, PlayOdds.REGULAR_POINTS)));
    }

    private static String percent(List<PlayOdds> groups) {
        return Math.round(100.0 * groups.stream().mapToInt(PlayOdds::played).sum()
                / groups.stream().mapToInt(PlayOdds::listed).sum()) + "%";
    }
}
