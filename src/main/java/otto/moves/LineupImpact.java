package otto.moves;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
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
 * where he is. A ruled-out starter's slot can still go to someone else.
 */
final class LineupImpact {

    private final LineupOptimizer optimizer;
    private final RosterSnapshot roster;
    private final WeekFacts week;
    private final Instant now;
    private final Map<String, String> positions;
    private final Map<String, Double> movable = new HashMap<>();
    private final List<LineupSwap> bestSwaps;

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
        this.bestSwaps = optimizer.swaps(roster.starters(), optimizer.assign(week.startingSlots(),
                movable, positions, roster.starters()).values(), movable);
    }

    /** Returns his projection this week, empty when he can't be moved. */
    OptionalDouble points(String playerId) {
        return movable.containsKey(playerId) ? OptionalDouble.of(movable.get(playerId))
                : OptionalDouble.empty();
    }

    /**
     * Returns the swap that sits a starter for a bench player who projects
     * at least as many points. It is the swap the best lineup makes for
     * him, or else the strongest bench player the best lineup leaves out.
     *
     * @param taken bench players another swap already starts
     */
    Optional<LineupSwap> sitting(String starter, Set<String> taken) {
        Optional<LineupSwap> best = bestSwaps.stream()
                .filter(swap -> swap.sitting().equals(starter))
                .findFirst();
        if (best.isPresent()) {
            return best.filter(swap -> !taken.contains(swap.starting())).filter(this::legalOnItsOwn);
        }
        return movable.keySet().stream()
                .filter(playerId -> !roster.starters().contains(playerId))
                .filter(playerId -> !taken.contains(playerId))
                .filter(playerId -> bestSwaps.stream()
                        .noneMatch(swap -> swap.starting().equals(playerId)))
                .filter(playerId -> movable.containsKey(starter))
                .map(bench -> new LineupSwap(bench, starter,
                        movable.get(bench) - movable.get(starter)))
                .filter(swap -> swap.gain() >= 0)
                .filter(this::legalOnItsOwn)
                .max(Comparator.comparingDouble(LineupSwap::gain)
                        .thenComparing(LineupSwap::starting));
    }

    /**
     * Returns the swap the best lineup makes to start a bench player, empty
     * when it doesn't start him or needs other changes to fit him in.
     */
    Optional<LineupSwap> starting(String bench) {
        return bestSwaps.stream()
                .filter(swap -> swap.starting().equals(bench))
                .filter(this::legalOnItsOwn)
                .findFirst();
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

    /**
     * Returns the starting slot a hurt starter leaves empty, or nothing when
     * he isn't in the lineup or his game has started.
     */
    OptionalInt slotLeftBy(String hurt) {
        int slot = roster.starters().indexOf(hurt);
        return slot < 0 || slot >= week.startingSlots().size()
                || locked(roster.playerTeams().get(hurt)) ? OptionalInt.empty()
                : OptionalInt.of(slot);
    }

    /** Returns the slot of the lowest-projected starter a player at this position could replace. */
    OptionalInt weakestSlotFor(String position) {
        List<String> starters = roster.starters();
        return IntStream.range(0, Math.min(starters.size(), week.startingSlots().size()))
                .filter(slot -> week.startingSlots().get(slot).accepts(position))
                .filter(slot -> movable.containsKey(starters.get(slot)))
                .boxed()
                .min(Comparator.comparingDouble(slot -> movable.get(starters.get(slot))))
                .map(OptionalInt::of).orElse(OptionalInt.empty());
    }

    /**
     * Returns the highest-projected bench player who can cover a starting
     * slot, either in it or by moving one other starter into it.
     */
    Optional<Cover> cover(int slot) {
        return movable.keySet().stream()
                .filter(playerId -> !roster.starters().contains(playerId))
                .flatMap(playerId -> cover(playerId, slot).stream())
                .max(Comparator.comparingDouble((Cover cover) -> movable.get(cover.playerId()))
                        .thenComparing(Cover::playerId));
    }

    private Optional<Cover> cover(String bench, int open) {
        List<Slot> slots = week.startingSlots();
        List<String> starters = roster.starters();
        if (slots.get(open).accepts(positions.get(bench))) {
            return Optional.of(new Cover(bench, slots.get(open), Optional.empty()));
        }
        return IntStream.range(0, Math.min(starters.size(), slots.size()))
                .filter(slot -> slot != open && slots.get(slot).accepts(positions.get(bench)))
                .filter(slot -> movable.containsKey(starters.get(slot))
                        && slots.get(open).accepts(positions.get(starters.get(slot))))
                .mapToObj(slot -> new Cover(bench, slots.get(slot), Optional.of(
                        new Shift(starters.get(slot), slots.get(open)))))
                .findFirst();
    }

    record Cover(String playerId, Slot slot, Optional<Shift> shift) {
    }

    record Shift(String starter, Slot to) {
    }

    boolean started(DirectoryPlayer player) {
        return locked(player.team());
    }

    OptionalDouble projection(DirectoryPlayer freeAgent) {
        return week.projections()
                .flatMap(table -> table.points(freeAgent.playerId(), freeAgent.position()))
                .map(OptionalDouble::of).orElse(OptionalDouble.empty());
    }

    private boolean legalOnItsOwn(LineupSwap swap) {
        Set<String> lineup = new HashSet<>(roster.starters());
        lineup.retainAll(movable.keySet());
        lineup.remove(swap.sitting());
        lineup.add(swap.starting());
        Map<String, Double> points = new HashMap<>(movable);
        points.keySet().retainAll(lineup);
        List<Slot> open = slotsExcept(starter -> !movable.containsKey(starter));
        return optimizer.assign(open, points, positions, lineup).size() == lineup.size();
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
