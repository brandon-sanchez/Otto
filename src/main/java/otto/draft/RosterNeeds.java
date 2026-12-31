package otto.draft;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import otto.league.LeagueWeek;
import otto.lineup.PlayerPositions;
import otto.market.MarketValuation.LeagueValues;
import otto.needs.RosterNeedsService;
import otto.snapshot.RosterSnapshot;

/**
 * Where a team is short of value for the years ahead. A rookie helps next
 * year and after, so this compares what each team's best players at a position
 * are worth in trades, where {@link RosterNeedsService} compares what they
 * score this week.
 */
record RosterNeeds(LeagueWeek league, LeagueValues values, RosterSnapshot user) {

    private static final Map<String, Integer> AGING_FROM = Map.of("RB", 28, "WR", 30, "TE", 31,
            "QB", 36);

    /** One position on the user's team against the rest of the league. */
    record Standing(Need need, int rank, int teams, double shareOfTypical) {

        boolean inBottomThird() {
            return rank > teams - teams / 3;
        }

        boolean inBottomHalf() {
            return rank > teams / 2;
        }
    }

    /** Returns the positions in the league's bottom third, the shortest first. */
    List<Need> needs() {
        return standings().stream().filter(Standing::inBottomThird).map(Standing::need).toList();
    }

    /** Returns every position the league starts, the user's shortest first. */
    List<Standing> standings() {
        return PlayerPositions.SKILL.stream()
                .flatMap(position -> standing(position).stream())
                .sorted(Comparator.comparingDouble(Standing::shareOfTypical))
                .toList();
    }

    private Optional<Standing> standing(String position) {
        int starters = starters(position);
        List<RosterSnapshot> teams = league.rosters().stream()
                .filter(roster -> !everyone(roster).isEmpty()).toList();
        if (starters == 0 || teams.isEmpty()) {
            return Optional.empty();
        }
        int his = worth(user, position, starters);
        List<Integer> worth = teams.stream().map(team -> worth(team, position, starters)).sorted()
                .toList();
        int better = (int) worth.stream().filter(value -> value > his).count();
        int worse = (int) worth.stream().filter(value -> value < his).count();
        double typical = Math.max(1, worth.get(worth.size() / 2));
        return Optional.of(new Standing(new Need(position, reason(position, starters, worse)),
                better + 1, teams.size(), his / typical));
    }

    private Need.Reason reason(String position, int starters, int worse) {
        List<Need.Held> best = bestAt(user, position).stream().limit(starters)
                .map(id -> new Need.Held(user.playerNames().getOrDefault(id, id),
                        Optional.ofNullable(values.ages().get(id)).map(Double::intValue)))
                .toList();
        boolean aging = !best.isEmpty() && best.stream().allMatch(player -> player.age()
                .filter(age -> age >= AGING_FROM.get(position)).isPresent());
        return aging ? new Need.Reason.Aging(best) : new Need.Reason.Thin(best, worse);
    }

    private int starters(String position) {
        return (int) league.week().startingSlots().stream()
                .filter(slot -> slot.dedicatedTo(position)
                        || "QB".equals(position) && slot.accepts(position))
                .count();
    }

    private int worth(RosterSnapshot team, String position, int starters) {
        return bestAt(team, position).stream().limit(starters).mapToInt(this::value).sum();
    }

    private List<String> bestAt(RosterSnapshot team, String position) {
        return everyone(team).stream()
                .filter(id -> position.equals(team.playerPositions().get(id)))
                .sorted(Comparator.comparingInt(this::value).reversed())
                .toList();
    }

    private int value(String playerId) {
        return values.values().getOrDefault(playerId, 0);
    }

    private static List<String> everyone(RosterSnapshot team) {
        return Stream.of(team.players(), team.reserve(), team.taxi()).flatMap(List::stream)
                .distinct().toList();
    }
}
