package otto.odds;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import otto.lineup.LineupOptimizer;
import otto.lineup.Slot;
import otto.snapshot.RosterSnapshot;

/**
 * A league's season as read from Sleeper, ready to be played out with its
 * rosters as they are or as a trade would leave them.
 *
 * @param teams the order every array here lists the teams in
 * @param scores what each team scored in each played week
 * @param opponents who each team plays in every week of the season
 * @param form what each player has lately been projected to score a
 *        game, in the league's scoring; a player with no projection is absent
 * @param sittingOut who can't play in each week left, the next week first
 */
record LeagueSeason(List<RosterSnapshot> teams, double[][] scores, int[][] opponents,
        Map<String, Double> form, Map<String, String> positions, List<Set<String>> sittingOut,
        List<Slot> slots, int playoffTeams) {

    int indexOf(RosterSnapshot team) {
        for (int index = 0; index < teams.size(); index++) {
            if (teams.get(index).rosterId() == team.rosterId()) {
                return index;
            }
        }
        throw new IllegalArgumentException("roster %d is not in the league"
                .formatted(team.rosterId()));
    }

    RemainingSeason asItStands(LineupOptimizer optimizer) {
        return withRosters(optimizer, Map.of());
    }

    /** @param changed the players of each team whose roster changes, by roster id */
    RemainingSeason withRosters(LineupOptimizer optimizer, Map<Integer, Set<String>> changed) {
        double[][] lineups = new double[sittingOut.size()][teams.size()];
        for (int team = 0; team < teams.size(); team++) {
            RosterSnapshot roster = teams.get(team);
            Set<String> players = changed.getOrDefault(roster.rosterId(),
                    Set.copyOf(roster.players()));
            for (int week = 0; week < lineups.length; week++) {
                lineups[week][team] = bestLineup(optimizer, players, sittingOut.get(week));
            }
        }
        return new RemainingSeason(scores, opponents, lineups, playoffTeams);
    }

    private double bestLineup(LineupOptimizer optimizer, Set<String> players,
            Set<String> unavailable) {
        Map<String, Double> points = new HashMap<>();
        players.stream().filter(form::containsKey).filter(id -> !unavailable.contains(id))
                .forEach(id -> points.put(id, form.get(id)));
        return optimizer.assign(slots, points, positions, Set.of()).values().stream()
                .mapToDouble(points::get).sum();
    }
}
