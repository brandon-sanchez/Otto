package otto.league;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import otto.check.WeekFacts;
import otto.directory.NameMatch;
import otto.lineup.GameWeek;
import otto.sleeper.LeagueRules;
import otto.sleeper.SleeperAdapter;
import otto.snapshot.RosterSnapshot;
import otto.snapshot.Snapshot;

/**
 * What an Ask tool needs to answer a question about the league rather
 * than about one team: the league document, every roster from the
 * latest Snapshot, and this week's facts.
 */
public record LeagueWeek(
        SleeperAdapter.League league,
        Snapshot snapshot,
        WeekFacts week) {

    public List<RosterSnapshot> rosters() {
        return snapshot.rosters();
    }

    /** Returns the user's own roster, or empty when no team in the league is his. */
    public Optional<RosterSnapshot> userRoster() {
        return snapshot.userRoster();
    }

    /**
     * The last week of the regular season, which is the week before the
     * playoffs start. Empty when the league document does not say.
     */
    public OptionalInt lastRegularWeek() {
        return league.playoffWeekStart() > 1
                ? OptionalInt.of(league.playoffWeekStart() - 1)
                : OptionalInt.empty();
    }

    /** Returns true once every regular-season week has passed; false when either week is unknown. */
    public boolean regularSeasonOver() {
        return past(lastRegularWeek());
    }

    /** Returns true once the league's final is over; false when either week is unknown. */
    public boolean playoffsOver() {
        return past(lastPlayoffWeek());
    }

    private boolean past(OptionalInt last) {
        OptionalInt now = week.weekNumber();
        return now.isPresent() && last.isPresent() && now.getAsInt() > last.getAsInt();
    }

    /**
     * The last week of the league's playoffs: one round for each halving
     * of the playoff field, each as long as the league's playoff rounds,
     * and never past week 18. A league that doesn't say how long its
     * rounds are plays one week each, Sleeper's default. Empty when the
     * league document doesn't say when the playoffs start or how many
     * teams make them.
     */
    public OptionalInt lastPlayoffWeek() {
        if (league.playoffWeekStart() <= 1 || league.playoffTeams() < 2) {
            return OptionalInt.empty();
        }
        int rounds = roundsToWin();
        int weeks = switch (playoffRounds()) {
            case ONE_WEEK -> rounds;
            case TWO_WEEK_FINAL -> rounds + 1;
            case TWO_WEEKS -> 2 * rounds;
        };
        return OptionalInt.of(Math.min(GameWeek.LAST_NFL_WEEK,
                league.playoffWeekStart() + weeks - 1));
    }

    /**
     * Returns the weeks one matchup is played over: the week alone, or both weeks of
     * its playoff round when the league plays that round over two. A round length the
     * league doesn't say is one week, Sleeper's default.
     */
    public List<Integer> matchupWeeks(int week) {
        int start = league.playoffWeekStart();
        int twoWeekRoundsFrom = switch (playoffRounds()) {
            case ONE_WEEK -> GameWeek.LAST_NFL_WEEK;
            case TWO_WEEKS -> start;
            case TWO_WEEK_FINAL -> start + roundsToWin() - 1;
        };
        int first = week - (week - twoWeekRoundsFrom) % 2;
        return start <= 1 || week < twoWeekRoundsFrom || first == GameWeek.LAST_NFL_WEEK
                ? List.of(week) : List.of(first, first + 1);
    }

    private int roundsToWin() {
        return 32 - Integer.numberOfLeadingZeros(league.playoffTeams() - 1);
    }

    private LeagueRules.PlayoffRounds playoffRounds() {
        return league.rules().playoffRounds().orElse(LeagueRules.PlayoffRounds.ONE_WEEK);
    }

    /**
     * Resolves a manager the user named against the league's teams. The
     * same matching rule as a player reference: an exact name wins over
     * a partial one, and ambiguity is never resolved by guessing.
     */
    public List<RosterSnapshot> managersMatching(String reference) {
        List<String> matches = NameMatch.resolve(reference,
                rosters().stream().map(roster -> String.valueOf(roster.rosterId())).toList(),
                rosterId -> rosterNamed(rosterId).map(RosterSnapshot::manager).orElse(null));
        return matches.stream().flatMap(rosterId -> rosterNamed(rosterId).stream()).toList();
    }

    private Optional<RosterSnapshot> rosterNamed(String rosterId) {
        return rosters().stream()
                .filter(roster -> String.valueOf(roster.rosterId()).equals(rosterId))
                .findFirst();
    }
}
