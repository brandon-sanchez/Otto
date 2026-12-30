package otto.injuries;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import otto.check.WeekFacts;
import otto.directory.DirectoryPlayer;
import otto.directory.PlayerHealth;
import otto.lineup.Slot;
import otto.snapshot.RosterSnapshot;

/**
 * Finds who could replace each Questionable starter, so that no two
 * replacements get in each other's way. NFL teams name their inactive
 * players 90 minutes before kickoff, so only someone whose own game hasn't
 * started by then can.
 */
final class Backups {

    /** The 90 minutes, less half an hour for the user to act. */
    private static final Duration TIME_TO_SWAP = Duration.ofMinutes(60);

    private static final Comparator<Pick> BEST_FIRST = Comparator
            .comparingDouble((Pick pick) -> pick.backup().points()).reversed()
            .thenComparing(pick -> pick.backup().shift().isPresent())
            .thenComparing(pick -> pick.backup().playerId());

    private final RosterSnapshot roster;
    private final WeekFacts week;
    private final Instant now;
    private Plan plan;

    Backups(RosterSnapshot roster, WeekFacts week, List<String> lineup, Instant now) {
        this.roster = roster;
        this.week = week;
        this.now = now;
        this.plan = new Plan(new ArrayList<>(lineup), Set.of(), Map.of());
    }

    /**
     * Gives as many of these starters as it can a backup from the bench,
     * with the highest total projection. Call it once, before any other method.
     *
     * @return whether every one of them got a backup
     */
    boolean coverFromBench(List<String> starters) {
        List<Candidate> bench = bench()
                .map(playerId -> new Candidate(playerId, name(playerId), position(playerId),
                        roster.playerTeams().get(playerId),
                        roster.playerHealth().get(playerId), false,
                        points(playerId, position(playerId))))
                .filter(each -> each.points() > 0)
                .sorted(Comparator.comparingDouble(Candidate::points).reversed())
                .toList();
        plan = bestPlan(plan, starters, 0, bench, plan);
        return plan.picks().size() == starters.size();
    }

    Optional<Backup> onBench(String starter) {
        return Optional.ofNullable(plan.picks().get(starter)).map(Pick::backup);
    }

    /**
     * Returns the best-projected free agent who could, and keeps him for this starter.
     *
     * @param leastPoints the fewest points he has to project to be worth a roster spot
     */
    Optional<Backup> freeAgent(String starter, Collection<DirectoryPlayer> players,
            Set<String> rostered, double leastPoints) {
        Optional<Pick> best = picks(plan, starter, players.stream()
                .filter(player -> !rostered.contains(player.playerId()))
                .map(player -> new Candidate(player.playerId(), player.fullName(),
                        player.position(), player.team(), player.health(), true,
                        points(player.playerId(), player.position()))))
                .filter(pick -> pick.backup().points() >= leastPoints)
                .min(BEST_FIRST);
        best.ifPresent(pick -> plan = plan.with(starter, pick));
        return best.map(Pick::backup);
    }

    private record Candidate(String playerId, String name, String position, String team,
            PlayerHealth health, boolean pickup, double points) {
    }

    private record Pick(Backup backup, String position) {
    }

    /** A lineup after every move so far, the players already moved in it, and each backup. */
    private record Plan(List<String> lineup, Set<String> moved, Map<String, Pick> picks) {

        Plan with(String starter, Pick pick) {
            List<String> after = new ArrayList<>(lineup);
            Set<String> movers = new HashSet<>(moved);
            pick.backup().shift().ifPresent(shift -> {
                movers.add(starter);
                movers.add(lineup.get(shift.index()));
                Collections.swap(after, lineup.indexOf(starter), shift.index());
            });
            Map<String, Pick> all = new HashMap<>(picks);
            all.put(starter, pick);
            return new Plan(after, movers, all);
        }

        long points() {
            return picks.values().stream().mapToLong(pick -> hundredths(pick.backup().points()))
                    .sum();
        }

        boolean beats(Plan other) {
            int more = Integer.compare(picks.size(), other.picks.size());
            int points = Long.compare(points(), other.points());
            return more > 0 || more == 0 && (points > 0
                    || points == 0 && moved.size() < other.moved.size());
        }

        boolean uses(String playerId) {
            return picks.values().stream()
                    .anyMatch(pick -> pick.backup().playerId().equals(playerId));
        }
    }

    /** Tries every way to cover the starters from {@code next} on; the first of equals wins. */
    private Plan bestPlan(Plan soFar, List<String> starters, int next, List<Candidate> bench,
            Plan best) {
        if (next == starters.size()) {
            return soFar.beats(best) ? soFar : best;
        }
        if (!couldBeat(soFar, starters.size() - next, bench, best)) {
            return best;
        }
        String starter = starters.get(next);
        for (Pick pick : picks(soFar, starter, bench.stream()).sorted(BEST_FIRST).toList()) {
            best = bestPlan(soFar.with(starter, pick), starters, next + 1, bench, best);
        }
        return bestPlan(soFar, starters, next + 1, bench, best);
    }

    /** Skips a branch that can't win, so a long bench doesn't make the search slow. */
    private boolean couldBeat(Plan soFar, int left, List<Candidate> bench, Plan best) {
        int most = soFar.picks().size() + left;
        long highest = soFar.points() + bench.stream()
                .filter(each -> !soFar.uses(each.playerId()))
                .limit(left)
                .mapToLong(each -> hundredths(each.points()))
                .sum();
        return most > best.picks().size()
                || most == best.picks().size() && highest >= best.points();
    }

    /** Whole hundredths, so the same players always add up to the same total. */
    private static long hundredths(double points) {
        return Math.round(points * 100);
    }

    private Stream<Pick> picks(Plan plan, String starter, Stream<Candidate> candidates) {
        Optional<Instant> kickoff = kickoff(roster.playerTeams().get(starter));
        int slot = plan.lineup().indexOf(starter);
        if (kickoff.isEmpty() || slot < 0) {
            return Stream.empty();
        }
        return candidates
                .filter(each -> each.points() > 0 && !plan.uses(each.playerId()))
                .filter(each -> each.health() == null
                        || !each.health().isWorseThan(PlayerHealth.PROBABLE))
                .flatMap(each -> picks(plan, each, starter, slot, kickoff.get()));
    }

    static boolean canWaitFor(Instant starterKickoff, Instant kickoff) {
        return !kickoff.isBefore(starterKickoff.minus(TIME_TO_SWAP));
    }

    /** Whether anyone on the bench is still free to start, however early he plays. */
    boolean benchStillOpen() {
        return bench().anyMatch(playerId -> kickoff(roster.playerTeams().get(playerId))
                .filter(now::isBefore).isPresent());
    }

    private Stream<String> bench() {
        return roster.players().stream()
                .filter(playerId -> !plan.lineup().contains(playerId)
                        && !roster.reserve().contains(playerId)
                        && !roster.taxi().contains(playerId));
    }

    /** The candidate in the starter's own slot, or in each slot he could trade into for him. */
    private Stream<Pick> picks(Plan plan, Candidate candidate, String starter, int slot,
            Instant starterKickoff) {
        Optional<Instant> kickoff = kickoff(candidate.team())
                .filter(time -> now.isBefore(time) && canWaitFor(starterKickoff, time));
        if (kickoff.isEmpty()) {
            return Stream.empty();
        }
        Backup direct = new Backup(candidate.playerId(), candidate.name(), candidate.pickup(),
                candidate.points(), kickoff.get(), Optional.empty());
        String position = position(starter);
        if (accepts(slot, candidate.position(), position)) {
            return Stream.of(new Pick(direct, candidate.position()));
        }
        if (plan.moved().contains(starter) || !slot(slot).modelledExactly()) {
            return Stream.empty();
        }
        return IntStream.range(0, plan.lineup().size())
                .filter(other -> other != slot && plan.lineup().get(other) != null)
                .filter(other -> slot(other).modelledExactly()
                        && slot(other).accepts(candidate.position())
                        && slot(other).accepts(position))
                .filter(other -> canMove(plan, plan.lineup().get(other), slot))
                .mapToObj(other -> new Pick(new Backup(direct.playerId(), direct.player(),
                        direct.pickup(), direct.points(), direct.kickoff(),
                        Optional.of(new Backup.Shift(other, slot(other),
                                name(plan.lineup().get(other)), slot(slot)))),
                        candidate.position()));
    }

    /** Whether a starter can go to a slot, with the backup he already has still fitting there. */
    private boolean canMove(Plan plan, String playerId, int slot) {
        Pick his = plan.picks().get(playerId);
        return !locked(playerId) && !plan.moved().contains(playerId)
                && slot(slot).accepts(position(playerId))
                && (his == null || slot(slot).accepts(his.position()));
    }

    /** A slot type Otto reads leniently is only known to take the position already in it. */
    private boolean accepts(int slot, String candidate, String starter) {
        return slot(slot).modelledExactly() ? slot(slot).accepts(candidate)
                : candidate.equals(starter);
    }

    private Slot slot(int index) {
        return week.startingSlots().get(index);
    }

    private double points(String playerId, String position) {
        return week.projections().flatMap(table -> table.points(playerId, position)).orElse(0.0);
    }

    private String position(String playerId) {
        return week.positionOf(roster, playerId).orElse("");
    }

    private String name(String playerId) {
        return roster.playerNames().getOrDefault(playerId, playerId);
    }

    private boolean locked(String playerId) {
        return week.games().map(games -> games.locked(roster.playerTeams().get(playerId), now))
                .orElse(false);
    }

    private Optional<Instant> kickoff(String team) {
        return week.games().flatMap(games -> games.lockFor(team));
    }
}
