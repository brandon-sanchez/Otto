package otto.moves;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.IntStream;

import otto.check.WeekFacts;
import otto.decisions.DropRanking;
import otto.directory.DirectoryPlayer;
import otto.lineup.LineupOptimizer;
import otto.lineup.LineupSwap;
import otto.lineup.Slot;
import otto.snapshot.RosterSnapshot;

/**
 * What one change to the user's lineup is worth this week, in projected
 * points. A player whose game has started, or who has no projection, stays
 * where he is. A ruled-out starter's slot can still go to a free agent.
 */
final class LineupImpact {

    private final LineupOptimizer optimizer;
    private final RosterSnapshot roster;
    private final WeekFacts week;
    private final Instant now;
    private final Map<String, String> positions;
    private final Map<String, Double> movable = new HashMap<>();

    LineupImpact(LineupOptimizer optimizer, RosterSnapshot roster, WeekFacts week, Instant now) {
        this.optimizer = optimizer;
        this.roster = roster;
        this.week = week;
        this.now = now;
        this.positions = week.positions(roster);
        for (String playerId : roster.players()) {
            if (roster.reserve().contains(playerId) || roster.taxi().contains(playerId)
                    || !week.canPlay(roster, playerId)
                    || locked(roster.playerTeams().get(playerId))) {
                continue;
            }
            week.projections().flatMap(table -> table.points(playerId, positions.get(playerId)))
                    .ifPresent(points -> movable.put(playerId, points));
        }
    }

    /** Returns his projection this week, empty when he can't be moved. */
    OptionalDouble points(String playerId) {
        return movable.containsKey(playerId) ? OptionalDouble.of(movable.get(playerId))
                : OptionalDouble.empty();
    }

    /**
     * Returns the swap that sits a starter for the bench player with the
     * highest projection, empty when none projects at least as many points.
     */
    Optional<LineupSwap> sitting(String starter) {
        return movable.keySet().stream()
                .filter(playerId -> !roster.starters().contains(playerId))
                .flatMap(bench -> swap(bench, starter).stream())
                .filter(swap -> swap.gain() >= 0)
                .max(Comparator.comparingDouble(LineupSwap::gain)
                        .thenComparing(LineupSwap::starting));
    }

    /** Returns the swap that starts a bench player and gains the most, empty when none is legal. */
    Optional<LineupSwap> starting(String bench) {
        return roster.starters().stream()
                .flatMap(starter -> swap(bench, starter).stream())
                .max(Comparator.comparingDouble(LineupSwap::gain)
                        .thenComparing(LineupSwap::sitting));
    }

    /**
     * Returns the bench player with the lowest projection at a position
     * that can be compared across the league, leaving one player out.
     */
    Optional<String> weakestBench(String except) {
        return movable.keySet().stream()
                .filter(playerId -> !roster.starters().contains(playerId))
                .filter(playerId -> !playerId.equals(except))
                .filter(playerId -> DropRanking.PRICED_POSITIONS.contains(
                        positions.getOrDefault(playerId, "")))
                .min(Comparator.comparingDouble((String playerId) -> movable.get(playerId))
                        .thenComparing(Comparator.naturalOrder()));
    }

    /** Returns how much a free agent adds to the user's best lineup. */
    double gainFrom(DirectoryPlayer freeAgent) {
        OptionalDouble points = projection(freeAgent);
        if (points.isEmpty() || locked(freeAgent.team())) {
            return 0;
        }
        List<Slot> open = slotsExcept(this::holdsHisSlot);
        Map<String, Double> withHim = new HashMap<>(movable);
        withHim.put(freeAgent.playerId(), points.getAsDouble());
        Map<String, String> places = new HashMap<>(positions);
        places.put(freeAgent.playerId(), freeAgent.position());
        return best(open, withHim, places) - best(open, movable, places);
    }

    OptionalDouble projection(DirectoryPlayer freeAgent) {
        return week.projections()
                .flatMap(table -> table.points(freeAgent.playerId(), freeAgent.position()))
                .map(OptionalDouble::of).orElse(OptionalDouble.empty());
    }

    private boolean holdsHisSlot(String starter) {
        return roster.players().contains(starter) && !movable.containsKey(starter)
                && (week.canPlay(roster, starter)
                        || locked(roster.playerTeams().get(starter)));
    }

    private double best(List<Slot> slots, Map<String, Double> points,
            Map<String, String> places) {
        return optimizer.assign(slots, points, places, roster.starters()).values().stream()
                .mapToDouble(points::get)
                .sum();
    }

    private Optional<LineupSwap> swap(String in, String out) {
        if (!movable.containsKey(in) || !movable.containsKey(out)
                || roster.starters().contains(in)) {
            return Optional.empty();
        }
        Set<String> lineup = new HashSet<>(roster.starters());
        lineup.retainAll(movable.keySet());
        lineup.remove(out);
        lineup.add(in);
        Map<String, Double> points = new HashMap<>(movable);
        points.keySet().retainAll(lineup);
        List<Slot> open = slotsExcept(starter -> !movable.containsKey(starter));
        Collection<String> placed = optimizer.assign(open, points, positions, lineup).values();
        return placed.size() == lineup.size()
                ? Optional.of(new LineupSwap(in, out, movable.get(in) - movable.get(out)))
                : Optional.empty();
    }

    private List<Slot> slotsExcept(Predicate<String> fixed) {
        List<String> starters = roster.starters();
        List<Slot> slots = week.startingSlots();
        return IntStream.range(0, Math.min(starters.size(), slots.size()))
                .filter(slot -> !fixed.test(starters.get(slot)))
                .mapToObj(slots::get)
                .toList();
    }

    private boolean locked(String team) {
        return week.games().map(games -> games.locked(team, now)).orElse(false);
    }
}
