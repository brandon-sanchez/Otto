package otto.decisions;

import java.util.OptionalInt;

import otto.directory.PlayerHealth;
import otto.research.ReturnTimeline;

/**
 * How long a rostered player is out, as his designation and his news
 * state it. Otto never estimates a return itself: without a designation
 * or a story that says so, he is not out for weeks.
 *
 * @param health his designation now
 * @param timeline what his news says about his return
 * @param week the NFL week now, empty when unknown
 * @param lastPlayoffWeek the last week of the league's playoffs, empty
 *        when the league does not say
 */
public record Absence(PlayerHealth health, ReturnTimeline timeline, OptionalInt week,
        OptionalInt lastPlayoffWeek) {

    /** The absence of a player whose news gives no timeline. */
    public static Absence unreported(PlayerHealth health) {
        return new Absence(health, new ReturnTimeline.Unknown(), OptionalInt.empty(),
                OptionalInt.empty());
    }

    /**
     * True when he misses more than this week: he is on IR or PUP, his
     * news says his season is over, or it gives two or more weeks out or
     * a return week after next week.
     */
    public boolean forWeeks() {
        if (health == PlayerHealth.IR || health == PlayerHealth.PUP) {
            return true;
        }
        return switch (timeline) {
            case ReturnTimeline.SeasonEnding _ -> true;
            case ReturnTimeline.WeeksOut out -> out.most() >= 2;
            case ReturnTimeline.ByWeek back -> week.isPresent()
                    && back.week() >= week.getAsInt() + 2;
            case ReturnTimeline.NoTimetable _, ReturnTimeline.Unknown _ -> false;
        };
    }

    /**
     * True when his news says he is out for the season, or out until
     * after the last week of the league's playoffs even at the short end
     * of the range it gives, since dropping him cannot be undone.
     */
    public boolean pastFantasyPlayoffs() {
        return switch (timeline) {
            case ReturnTimeline.SeasonEnding _ -> true;
            case ReturnTimeline.WeeksOut out -> week.isPresent() && lastPlayoffWeek.isPresent()
                    && week.getAsInt() + out.fewest() > lastPlayoffWeek.getAsInt();
            case ReturnTimeline.ByWeek back -> lastPlayoffWeek.isPresent()
                    && back.week() > lastPlayoffWeek.getAsInt();
            case ReturnTimeline.NoTimetable _, ReturnTimeline.Unknown _ -> false;
        };
    }
}
