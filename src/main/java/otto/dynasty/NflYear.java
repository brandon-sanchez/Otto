package otto.dynasty;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Month;
import java.time.MonthDay;
import java.time.ZoneId;

/**
 * Where a day falls in the NFL's contract year, which turns over in March
 * when deals run out and free agency opens.
 *
 * @param season the season whose contracts are in force
 */
record NflYear(int season, LocalDate today) {

    private static final MonthDay FREE_AGENCY_OPENS = MonthDay.of(Month.MARCH, 14);
    private static final MonthDay KICKOFF = MonthDay.of(Month.SEPTEMBER, 1);
    private static final ZoneId LEAGUE_OFFICE = ZoneId.of("America/New_York");

    static NflYear at(Instant now) {
        LocalDate today = now.atZone(LEAGUE_OFFICE).toLocalDate();
        boolean open = !MonthDay.from(today).isBefore(FREE_AGENCY_OPENS);
        return new NflYear(open ? today.getYear() : today.getYear() - 1, today);
    }

    /** Returns the next season to kick off, which until September is this calendar year's. */
    int next() {
        return today.isBefore(LocalDate.of(today.getYear(), KICKOFF.getMonth(),
                KICKOFF.getDayOfMonth())) ? today.getYear() : today.getYear() + 1;
    }

    /**
     * Returns when a deal that pays through a season runs out: "in March" when that
     * is the coming one, or "in 2029". The season has to have started first.
     */
    String freeAgency(int through) {
        return through == season && next() > season ? "in March" : "in " + (through + 1);
    }
}
