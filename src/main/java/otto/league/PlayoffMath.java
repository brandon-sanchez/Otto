package otto.league;

import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import otto.snapshot.RosterSnapshot;

/**
 * What is already certain about the playoffs, whatever happens in the
 * games left. Every game counts as winnable by either side, even between
 * two teams that both need it, so a team this calls open may in fact be
 * settled, never the other way round.
 *
 * <p>Games left come from each team's own record rather than from the
 * calendar. A win is worth two points here and a tie one, so a tie counts
 * as half a win in whole numbers.
 */
public final class PlayoffMath {

    private static final int WIN = 2;
    private static final int TIE = 1;

    private PlayoffMath() {
    }

    /** Whether a team is certain to make the playoffs, certain to miss them, or neither. */
    public enum Fate {
        IN, OUT, OPEN
    }

    /**
     * Returns the team's fate. It is out when at least as many teams as
     * there are spots already stand above the best finish it can reach,
     * and in when fewer other teams than that can still reach where it
     * stands now. The points tiebreaker can't change either.
     *
     * @param teams every team in the league
     * @param playoffTeams how many teams make the playoffs
     * @param lastWeek the last week of the regular season
     */
    public static Fate fate(List<RosterSnapshot> teams, RosterSnapshot team, int playoffTeams,
            int lastWeek) {
        int best = mostWinPoints(team, lastWeek);
        long above = others(teams, team).filter(other -> winPoints(other) > best).count();
        if (above >= playoffTeams) {
            return Fate.OUT;
        }
        return certainAt(teams, team, winPoints(team), playoffTeams, lastWeek) ? Fate.IN
                : Fate.OPEN;
    }

    /**
     * Returns the fewest of its remaining games the team must win to be
     * certain of a spot, or empty when winning them all still leaves it
     * to other results.
     */
    public static Optional<Integer> winsToClinch(List<RosterSnapshot> teams,
            RosterSnapshot team, int playoffTeams, int lastWeek) {
        return IntStream.rangeClosed(0, gamesLeft(team, lastWeek))
                .filter(wins -> certainAt(teams, team, winPoints(team) + WIN * wins,
                        playoffTeams, lastWeek))
                .boxed()
                .findFirst();
    }

    /** Returns how many regular-season games the team has left by its own record. */
    public static int gamesLeft(RosterSnapshot team, int lastWeek) {
        return Math.max(0, lastWeek - team.teamRecord().games());
    }

    private static boolean certainAt(List<RosterSnapshot> teams, RosterSnapshot team,
            int standing, int playoffTeams, int lastWeek) {
        return others(teams, team)
                .filter(other -> mostWinPoints(other, lastWeek) >= standing)
                .count() < playoffTeams;
    }

    private static Stream<RosterSnapshot> others(List<RosterSnapshot> teams,
            RosterSnapshot team) {
        return teams.stream().filter(other -> other.rosterId() != team.rosterId());
    }

    private static int winPoints(RosterSnapshot team) {
        return WIN * team.teamRecord().wins() + TIE * team.teamRecord().ties();
    }

    private static int mostWinPoints(RosterSnapshot team, int lastWeek) {
        return winPoints(team) + WIN * gamesLeft(team, lastWeek);
    }
}
