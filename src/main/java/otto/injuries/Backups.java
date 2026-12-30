package otto.injuries;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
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
 * Finds who could replace a Questionable starter. NFL teams name their
 * inactive players 90 minutes before kickoff, so only someone whose own
 * game hasn't started by then can.
 */
final class Backups {

    /** The 90 minutes, less half an hour for the user to act. */
    private static final Duration TIME_TO_SWAP = Duration.ofMinutes(60);

    private final RosterSnapshot roster;
    private final WeekFacts week;
    private final List<String> lineup;
    private final Instant now;
    private final Set<String> used = new HashSet<>();
    private final Set<String> settled = new HashSet<>();

    Backups(RosterSnapshot roster, WeekFacts week, List<String> lineup, Instant now) {
        this.roster = roster;
        this.week = week;
        this.lineup = new ArrayList<>(lineup);
        this.now = now;
    }

    Optional<Backup> onBench(String starter) {
        return best(starter, bench()
                .map(playerId -> new Candidate(playerId, name(playerId),
                        week.positionOf(roster, playerId).orElse(""),
                        roster.playerTeams().get(playerId),
                        roster.playerHealth().get(playerId), false)), 0);
    }

    /**
     * Returns the best-projected free agent who could.
     *
     * @param leastPoints the fewest points he has to project to be worth a roster spot
     */
    Optional<Backup> freeAgent(String starter, Collection<DirectoryPlayer> players,
            Set<String> rostered, double leastPoints) {
        return best(starter, players.stream()
                .filter(player -> !rostered.contains(player.playerId()))
                .map(player -> new Candidate(player.playerId(), player.fullName(),
                        player.position(), player.team(), player.health(), true)), leastPoints);
    }

    private record Candidate(String playerId, String name, String position, String team,
            PlayerHealth health, boolean pickup) {
    }

    private Optional<Backup> best(String starter, Stream<Candidate> candidates,
            double leastPoints) {
        Optional<Instant> kickoff = kickoff(roster.playerTeams().get(starter));
        int slot = lineup.indexOf(starter);
        if (kickoff.isEmpty() || slot < 0) {
            return Optional.empty();
        }
        Optional<Backup> best = candidates
                .filter(each -> !used.contains(each.playerId()))
                .filter(each -> each.health() == null
                        || !each.health().isWorseThan(PlayerHealth.PROBABLE))
                .flatMap(each -> backup(each, starter, slot, kickoff.get()).stream())
                .filter(backup -> backup.points() > 0 && backup.points() >= leastPoints)
                .max(Comparator.comparingDouble(Backup::points)
                        .thenComparing(backup -> backup.shift().isEmpty())
                        .thenComparing(Backup::playerId, Comparator.reverseOrder()));
        best.ifPresent(backup -> {
            used.add(backup.playerId());
            settled.add(starter);
            backup.shift().ifPresent(shift -> {
                settled.add(lineup.get(shift.index()));
                Collections.swap(lineup, slot, shift.index());
            });
        });
        return best;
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
                .filter(playerId -> !lineup.contains(playerId)
                        && !roster.reserve().contains(playerId)
                        && !roster.taxi().contains(playerId));
    }

    private Optional<Backup> backup(Candidate candidate, String starter, int slot,
            Instant starterKickoff) {
        Optional<Instant> kickoff = kickoff(candidate.team())
                .filter(time -> now.isBefore(time) && canWaitFor(starterKickoff, time));
        Optional<Double> points = week.projections()
                .flatMap(table -> table.points(candidate.playerId(), candidate.position()));
        if (kickoff.isEmpty() || points.isEmpty()) {
            return Optional.empty();
        }
        Backup direct = new Backup(candidate.playerId(), candidate.name(), candidate.pickup(),
                points.get(), kickoff.get(), Optional.empty());
        String position = position(starter);
        if (accepts(slot, candidate.position(), position)) {
            return Optional.of(direct);
        }
        if (settled.contains(starter)) {
            return Optional.empty();
        }
        return IntStream.range(0, lineup.size())
                .filter(other -> other != slot && lineup.get(other) != null)
                .filter(other -> !locked(lineup.get(other)))
                .filter(other -> !settled.contains(lineup.get(other)))
                .filter(other -> slot(other).modelledExactly() && slot(slot).modelledExactly())
                .filter(other -> slot(other).accepts(candidate.position())
                        && slot(other).accepts(position)
                        && slot(slot).accepts(position(lineup.get(other))))
                .mapToObj(other -> new Backup(direct.playerId(), direct.player(), direct.pickup(),
                        direct.points(), direct.kickoff(), Optional.of(new Backup.Shift(
                                other, slot(other), name(lineup.get(other)), slot(slot)))))
                .findFirst();
    }

    /** A slot type Otto reads leniently is only known to take the position already in it. */
    private boolean accepts(int slot, String candidate, String starter) {
        return slot(slot).modelledExactly() ? slot(slot).accepts(candidate)
                : candidate.equals(starter);
    }

    private Slot slot(int index) {
        return week.startingSlots().get(index);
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
