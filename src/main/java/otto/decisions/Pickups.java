package otto.decisions;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.stream.Stream;

import otto.check.WeekFacts;
import otto.directory.DirectoryPlayer;
import otto.directory.PlayerHealth;
import otto.snapshot.RosterSnapshot;

/**
 * Chooses the free agent a roster plan for one player decision may add,
 * or explains why it adds nobody.
 *
 * <p>A free agent is worth a roster spot only when he projects more this
 * week than the user's weakest bench player. The injured player's own
 * position comes first when his slot needs him: when no healthy player
 * on the bench can take his place this week, or when he is out for weeks
 * or losing his role, so the pickup might replace him. A quarterback in
 * a Superflex or 2QB league needs a healthy quarterback for every slot
 * dedicated to one, so one healthy backup is not always enough. Otherwise his position is left out, and
 * the pickup is the free agent at another position who beats the user's
 * weakest player there by the most.
 */
public final class Pickups {

    /** The positions a pickup at another position than the injured player's may play. */
    private static final Set<String> OTHER_POSITIONS = Set.copyOf(DropRanking.PRICED_POSITIONS);

    private static final String QB = "QB";

    private Pickups() {
    }

    /** The free agent a plan may add, or why there is none. */
    public sealed interface Choice {

        /** Returns why this is the pickup, or why there is none, in plain words. */
        String reason();

        /** Returns the id of the free agent, empty when there is none. */
        default Optional<String> playerId() {
            return this instanceof Found found ? Optional.of(found.player().playerId())
                    : Optional.empty();
        }
    }

    /**
     * A free agent worth adding.
     *
     * @param reason why he is the pickup, in plain words
     */
    public record Found(DirectoryPlayer player, String reason) implements Choice {
    }

    /**
     * No free agent is worth adding.
     *
     * @param reason why not, in plain words
     */
    public record None(String reason) implements Choice {
    }

    /**
     * The player a decision is about.
     *
     * @param replaceable whether a pickup at his own position is worth a
     *        look even while a healthy backup could start in his place:
     *        true when he is out for weeks, or when his role is slipping
     *        and the pickup might take his roster spot
     */
    public record Subject(String playerId, boolean replaceable) {
    }

    /**
     * Returns the best free agent to add for this decision.
     *
     * @param rostered every player rostered anywhere in the league
     */
    public static Choice choose(RosterSnapshot roster, WeekFacts week, Subject subject,
            Collection<DirectoryPlayer> directory, Set<String> rostered) {
        OptionalDouble weakestBench = weakestBench(roster, week, subject.playerId());
        List<DirectoryPlayer> beatBench = directory.stream()
                .filter(player -> !rostered.contains(player.playerId()))
                .filter(player -> player.team() != null && !player.team().isBlank())
                .filter(player -> player.health() == null || !player.health().rulesOutPlaying())
                .filter(player -> week.games().map(games -> !games.onBye(player.team()))
                        .orElse(true))
                .filter(player -> projection(week, player.playerId(), player.position())
                        .filter(points -> weakestBench.isEmpty()
                                || points > weakestBench.getAsDouble())
                        .isPresent())
                .toList();
        String position = roster.playerPositions().getOrDefault(subject.playerId(), "");
        boolean needed = subject.replaceable() || !covered(roster, week, subject, position);
        if (needed) {
            Optional<DirectoryPlayer> atHisPosition = beatBench.stream()
                    .filter(player -> position.equals(player.position()))
                    .max(byProjection(week));
            if (atHisPosition.isPresent()) {
                return new Found(atHisPosition.get(), "the best projected free agent at his "
                        + "position" + (weakestBench.isPresent()
                                ? ", who beats your weakest bench player this week" : ""));
            }
        }
        return beatBench.stream()
                .filter(player -> OTHER_POSITIONS.contains(player.position()))
                .filter(player -> !position.equals(player.position()))
                .filter(player -> upgrade(roster, week, subject.playerId(), player,
                        weakestBench) > 0)
                .max(Comparator.comparingDouble((DirectoryPlayer player) -> upgrade(roster, week,
                                subject.playerId(), player, weakestBench))
                        .thenComparing(DirectoryPlayer::playerId, Comparator.reverseOrder()))
                .<Choice>map(player -> new Found(player, "the free agent who beats your weakest "
                        + "%s by the most this week".formatted(player.position())))
                .orElseGet(() -> new None(noPickup(needed, position, weakestBench)));
    }

    private static String noPickup(boolean needed, String position, OptionalDouble weakestBench) {
        String bar = weakestBench.isPresent()
                ? "projects more this week than your weakest bench player (%s)"
                        .formatted(format(weakestBench.getAsDouble()))
                : "has a projection this week";
        return needed
                ? "no free agent " + bar
                : "a healthy player on your roster can take his place this week, so a %s "
                        .formatted(position) + "pickup isn't needed, and no free agent at "
                        + "another position " + bar + " and beats your weakest player there";
    }

    /**
     * True when the roster can fill his place this week without a pickup
     * at his position: he is not in the lineup, or a healthy bench player
     * at his position can start instead. A quarterback is covered only
     * when the healthy quarterbacks left can fill every slot that takes a
     * quarterback.
     */
    private static boolean covered(RosterSnapshot roster, WeekFacts week, Subject subject,
            String position) {
        if (QB.equals(position)) {
            long slots = week.startingSlots().stream()
                    .filter(slot -> slot.dedicatedTo(QB))
                    .count();
            return healthy(roster, week, subject.playerId(), QB).count() >= slots;
        }
        int slotIndex = roster.starters().indexOf(subject.playerId());
        if (slotIndex < 0 || slotIndex >= week.startingSlots().size()) {
            return true;
        }
        return healthy(roster, week, subject.playerId(), position)
                .anyMatch(playerId -> !roster.starters().contains(playerId));
    }

    private static Stream<String> healthy(RosterSnapshot roster, WeekFacts week,
            String subject, String position) {
        return active(roster, subject)
                .filter(playerId -> position.equals(roster.playerPositions().get(playerId)))
                .filter(playerId -> !roster.playerHealth()
                        .getOrDefault(playerId, PlayerHealth.ACTIVE)
                        .isWorseThan(PlayerHealth.PROBABLE))
                .filter(playerId -> week.canPlay(roster, playerId));
    }

    /**
     * How far a free agent out-projects the user's weakest player at his
     * position this week, or the weakest bench player when the user has
     * nobody there with a projection.
     */
    private static double upgrade(RosterSnapshot roster, WeekFacts week, String subject,
            DirectoryPlayer player, OptionalDouble weakestBench) {
        double points = projection(week, player.playerId(), player.position()).orElseThrow();
        OptionalDouble weakest = active(roster, subject)
                .filter(playerId -> player.position()
                        .equals(roster.playerPositions().get(playerId)))
                .flatMap(playerId -> projection(week, playerId, player.position()).stream())
                .mapToDouble(Double::doubleValue)
                .min();
        return points - (weakest.isPresent() ? weakest.getAsDouble()
                : weakestBench.orElse(0));
    }

    /**
     * Returns the lowest projection this week among the user's bench
     * players at a position the market prices, the subject left out;
     * empty when none has a projection.
     */
    private static OptionalDouble weakestBench(RosterSnapshot roster, WeekFacts week,
            String subject) {
        return active(roster, subject)
                .filter(playerId -> !roster.starters().contains(playerId))
                .flatMap(playerId -> {
                    String position = roster.playerPositions().getOrDefault(playerId, "");
                    return OTHER_POSITIONS.contains(position)
                            ? projection(week, playerId, position).stream()
                            : Stream.empty();
                })
                .mapToDouble(Double::doubleValue)
                .min();
    }

    private static Stream<String> active(RosterSnapshot roster, String subject) {
        Set<String> players = new LinkedHashSet<>(roster.players());
        players.remove(subject);
        players.removeAll(roster.reserve());
        players.removeAll(roster.taxi());
        return players.stream();
    }

    private static Comparator<DirectoryPlayer> byProjection(WeekFacts week) {
        return Comparator.comparingDouble((DirectoryPlayer player) ->
                        projection(week, player.playerId(), player.position()).orElseThrow())
                .thenComparing(DirectoryPlayer::playerId, Comparator.reverseOrder());
    }

    private static Optional<Double> projection(WeekFacts week, String playerId, String position) {
        return week.projections().flatMap(table -> table.points(playerId, position));
    }

    private static String format(double points) {
        return String.format(Locale.ROOT, "%.1f", points);
    }
}
