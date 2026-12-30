package otto.ask;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Component;

import otto.advice.ToolAnswer;
import otto.directory.NameMatch;
import otto.directory.PlayerHealth;
import otto.league.UserWeek;
import otto.lineup.LineupOptimizer;
import otto.lineup.LineupSwap;
import otto.lineup.Slot;

/**
 * The deterministic core behind the Ask lane's lineup tools. Every
 * number here is Java arithmetic over the league's own scoring; the
 * model only reads what this class computes.
 *
 * A slot's points are what the lineup actually scores as set: a starter
 * who cannot play (ruled out, on bye) or who has no projection counts
 * zero, so the current and optimal totals compare like for like.
 * Locked players keep their slots - Sleeper locks a player at kickoff,
 * bench included - so the optimizer only reshuffles what the user can
 * still change.
 */
@Component
public class LineupPlanner {

    private static final String NO_WEEK_MATH =
            "I have no projections or starting slots for this week yet";

    /** The note on a player whose health rules him out, followed by that health. */
    static final String CANNOT_PLAY = "cannot play: ";

    /** The note on a player whose team has no game this week. */
    static final String ON_BYE = "on bye";

    /** The note on a player whose game has started. */
    static final String LOCKED = "locked";

    private final LineupOptimizer optimizer;

    public LineupPlanner(LineupOptimizer optimizer) {
        this.optimizer = optimizer;
    }

    /** One starting slot and who fills it. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SlotLine(String slot, String player, String position, String team,
            String projection, String note) {
    }

    /** One bench player. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BenchLine(String player, String position, String team, String health,
            String projection, String note) {
    }

    public record RosterStatus(String week, String manager, String startersProjected,
            List<SlotLine> starters, List<BenchLine> bench, List<BenchLine> reserve,
            List<BenchLine> taxi) {
    }

    /**
     * One swap and what it gains.
     *
     * @param reason why, as Telegram HTML, or null when there is no checked
     *        reason
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Swap(String startId, String start, String sitId, String sit, String slot,
            String gain, String reason) {

        Swap withReason(String text) {
            return new Swap(startId, start, sitId, sit, slot, gain, text);
        }
    }

    /**
     * One week's recommended lineup.
     *
     * @param message the answer the user reads, written from these
     *        figures by {@link LineupMessage}; null until it is written
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LineupPlan(String week, String currentProjected, String optimalProjected,
            String delta, List<SlotLine> optimal, List<BenchLine> bench,
            List<BenchLine> reserve, List<BenchLine> taxi, List<Swap> swaps, String message) {

        LineupPlan withMessage(String text) {
            return new LineupPlan(week, currentProjected, optimalProjected, delta, optimal,
                    bench, reserve, taxi, swaps, text);
        }

        LineupPlan withSwaps(List<Swap> explained) {
            return new LineupPlan(week, currentProjected, optimalProjected, delta, optimal,
                    bench, reserve, taxi, explained, message);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record WhatIf(String week, String start, String sit, String slot,
            String currentProjected, String projected, String delta, boolean legal,
            List<String> notes) {
    }

    public RosterStatus rosterStatus(UserWeek team, Instant now) {
        List<SlotLine> starters = new ArrayList<>();
        for (int index = 0; index < team.slots().size(); index++) {
            starters.add(slotLine(team, now, team.slots().get(index).name(),
                    team.starterAt(index)));
        }

        List<BenchLine> bench = rosterLines(team, now, team.bench());
        List<BenchLine> reserve = team.supportsReserve()
                ? rosterLines(team, now, team.reserve()) : null;
        List<BenchLine> taxi = team.supportsTaxi()
                ? rosterLines(team, now, team.taxi()) : null;

        return new RosterStatus(
                team.weekKey().orElse(null),
                team.roster().ownerName(),
                points(lineupTotal(team, team.starters())),
                starters,
                bench,
                reserve,
                taxi);
    }

    private List<BenchLine> rosterLines(UserWeek team, Instant now, List<String> playerIds) {
        return playerIds.stream()
                .map(playerId -> new BenchLine(
                        team.name(playerId),
                        team.position(playerId).orElse(null),
                        team.team(playerId),
                        team.health(playerId).name(),
                        team.projection(playerId),
                        note(team, now, playerId)))
                .sorted(Comparator.comparingInt(line -> positionRank(line.position())))
                .toList();
    }

    private static int positionRank(String position) {
        return switch (position == null ? "" : position) {
            case "QB" -> 0;
            case "RB" -> 1;
            case "WR" -> 2;
            case "TE" -> 3;
            case "K" -> 4;
            case "DEF" -> 5;
            default -> 6;
        };
    }

    public ToolAnswer<LineupPlan> recommend(UserWeek team, Instant now) {
        if (!team.hasLineupMath()) {
            return ToolAnswer.unavailable(NO_WEEK_MATH);
        }
        List<Slot> slots = team.slots();
        Map<String, Double> movable = movablePoints(team, now);
        Map<Integer, String> optimal = optimalLineup(team, now, movable);

        double current = lineupTotal(team, team.starters());
        double best = lineupTotal(team, optimal.values());

        List<SlotLine> lines = new ArrayList<>();
        for (int index = 0; index < slots.size(); index++) {
            lines.add(slotLine(team, now, slots.get(index).name(), optimal.get(index)));
        }

        Map<String, Double> swappable = swappablePoints(team, now, movable);
        List<Swap> swaps = samePositionFirst(team,
                        optimizer.swaps(team.starters(), optimal.values(), swappable), swappable)
                .stream()
                .map(swap -> new Swap(
                        swap.starting(),
                        team.name(swap.starting()),
                        swap.sitting(),
                        team.name(swap.sitting()),
                        slotOf(slots, optimal, swap.starting()),
                        signed(swap.gain()),
                        null))
                .toList();
        List<String> proposedBench = team.roster().players().stream()
                .filter(playerId -> !optimal.containsValue(playerId))
                .filter(playerId -> !team.reserve().contains(playerId))
                .filter(playerId -> !team.taxi().contains(playerId))
                .toList();

        return ToolAnswer.of(new LineupPlan(
                team.weekKey().orElse(null),
                points(current),
                points(best),
                signed(best - current),
                lines,
                rosterLines(team, now, proposedBench),
                team.supportsReserve() ? rosterLines(team, now, team.reserve()) : null,
                team.supportsTaxi() ? rosterLines(team, now, team.taxi()) : null,
                swaps,
                null));
    }

    /**
     * Prices one hypothetical change before the user acts. Without a
     * player to sit, the weakest starter whose slot accepts the
     * incoming player makes the room - the swap the user would make.
     */
    public ToolAnswer<WhatIf> whatIf(UserWeek team, Instant now, String start, String sit) {
        if (!team.hasLineupMath()) {
            return ToolAnswer.unavailable(NO_WEEK_MATH);
        }

        List<String> startMatches = resolve(team, start);
        if (startMatches.size() != 1) {
            return ToolAnswer.unavailable(describeNoMatch(team, start, startMatches));
        }
        String startId = startMatches.getFirst();
        if (team.starters().contains(startId)) {
            return ToolAnswer.unavailable(
                    "%s already starts for you this week".formatted(team.name(startId)));
        }

        SlotChoice choice = slotToFree(team, startId, now, sit);
        if (choice instanceof SlotChoice.Rejected rejected) {
            return ToolAnswer.unavailable(rejected.reason());
        }
        int slotIndex = ((SlotChoice.Found) choice).index();

        String sitId = team.starterAt(slotIndex);
        Slot slot = team.slots().get(slotIndex);
        double current = lineupTotal(team, team.starters());
        double projected = current - slotPoints(team, sitId) + slotPoints(team, startId);

        // Legal means Sleeper would take the change: the slot accepts
        // the position and neither player has locked. A bye or ruled-out
        // player is a legal choice and a certain zero - the notes say so.
        Optional<String> startPosition = team.position(startId);
        boolean fits = team.fits(startId, slot);
        boolean startLocked = team.locked(startId, now);
        boolean sitLocked = sitId != null && team.locked(sitId, now);

        List<String> notes = new ArrayList<>();
        if (!fits) {
            notes.add("Sleeper will not take %s in the %s slot"
                    .formatted(aPlayerAt(startPosition), slot.label()));
        }
        if (startLocked) {
            notes.add("%s has already locked this week".formatted(team.name(startId)));
        }
        if (sitLocked) {
            notes.add("%s has already locked this week".formatted(team.name(sitId)));
        }
        addZeroNote(team, startId, notes);
        addZeroNote(team, sitId, notes);

        return ToolAnswer.of(new WhatIf(
                team.weekKey().orElse(null),
                team.name(startId),
                sitId == null ? null : team.name(sitId),
                slot.name(),
                points(current),
                points(projected),
                signed(projected - current),
                fits && !startLocked && !sitLocked,
                notes));
    }

    /** Which starting slot a what-if would free, or why it cannot. */
    private sealed interface SlotChoice {

        record Found(int index) implements SlotChoice {
        }

        record Rejected(String reason) implements SlotChoice {
        }
    }

    /**
     * The starting slot the incoming player would take: the one whose
     * starter the user named, or the weakest slot his position fits
     * when the user named nobody.
     *
     * Picking for the user only ever picks a slot he can still free.
     * A locked starter cannot come out, so the weakest slot on the
     * board is the wrong answer when that starter's game has kicked
     * off; naming him explicitly still prices the swap and says it is
     * not legal.
     */
    private SlotChoice slotToFree(UserWeek team, String startId, Instant now, String sit) {
        if (sit == null || sit.isBlank()) {
            Optional<String> position = team.position(startId);
            List<Integer> accepting = IntStream.range(0, team.slots().size())
                    .filter(index -> team.fits(startId, team.slots().get(index)))
                    .boxed()
                    .toList();
            if (accepting.isEmpty()) {
                return new SlotChoice.Rejected(
                        "no starting slot of yours accepts %s".formatted(aPlayerAt(position)));
            }
            return accepting.stream()
                    .filter(index -> !starterLocked(team, index, now))
                    .min(Comparator.comparingDouble(
                            index -> slotPoints(team, team.starterAt(index))))
                    .<SlotChoice>map(SlotChoice.Found::new)
                    .orElseGet(() -> new SlotChoice.Rejected(
                            "every slot that takes %s has already locked this week"
                                    .formatted(aPlayerAt(position))));
        }

        List<String> matches = resolve(team, sit);
        if (matches.size() != 1) {
            return new SlotChoice.Rejected(describeNoMatch(team, sit, matches));
        }
        int index = team.starters().indexOf(matches.getFirst());
        if (index < 0 || index >= team.slots().size()) {
            return new SlotChoice.Rejected("%s does not start for you this week"
                    .formatted(team.name(matches.getFirst())));
        }
        return new SlotChoice.Found(index);
    }

    /** Returns the player {@link #recommend} puts in each starting slot, null where nobody fits. */
    List<String> bestLineup(UserWeek team, Instant now) {
        Map<Integer, String> optimal = optimalLineup(team, now, movablePoints(team, now));
        return IntStream.range(0, team.slots().size()).mapToObj(optimal::get).toList();
    }

    /**
     * The optimal legal lineup as slot index to player id. Locked
     * starters keep their slots; the optimizer fills the rest with the
     * players the user can still move. When those are the players who
     * start now, everyone keeps his slot.
     */
    private Map<Integer, String> optimalLineup(UserWeek team, Instant now,
            Map<String, Double> movable) {
        List<Slot> slots = team.slots();

        Map<Integer, String> fixed = new LinkedHashMap<>();
        List<Integer> openSlots = new ArrayList<>();
        for (int index = 0; index < slots.size(); index++) {
            String playerId = team.starterAt(index);
            if (playerId != null && team.locked(playerId, now)) {
                fixed.put(index, playerId);
            } else {
                openSlots.add(index);
            }
        }

        Map<Integer, String> assigned = optimizer.assign(
                openSlots.stream().map(slots::get).toList(),
                movable,
                team.positions(),
                team.starters());

        Map<Integer, String> optimal = new LinkedHashMap<>(fixed);
        assigned.forEach((openIndex, playerId) -> optimal.put(openSlots.get(openIndex), playerId));

        Map<Integer, String> current = new LinkedHashMap<>();
        for (int index = 0; index < slots.size(); index++) {
            if (team.starterAt(index) != null) {
                current.put(index, team.starterAt(index));
            }
        }
        return Set.copyOf(current.values()).equals(Set.copyOf(optimal.values())) ? current
                : optimal;
    }

    /**
     * Projected points for every player the user can still start and
     * still move: able to play this week and not locked.
     */
    private Map<String, Double> movablePoints(UserWeek team, Instant now) {
        Map<String, Double> points = new HashMap<>();
        for (String playerId : team.roster().players()) {
            if (team.reserve().contains(playerId) || team.taxi().contains(playerId)
                    || !team.canPlay(playerId) || team.locked(playerId, now)) {
                continue;
            }
            team.points(playerId).ifPresent(projected -> points.put(playerId, projected));
        }
        return points;
    }

    /**
     * The movable players plus every unlocked starter who scores
     * nothing as set: one on bye, ruled out or unprojected. Benching
     * him is a real swap the user can make, so he must be pairable even
     * though he can never be picked to start.
     */
    private Map<String, Double> swappablePoints(UserWeek team, Instant now,
            Map<String, Double> movable) {
        Map<String, Double> points = new HashMap<>(movable);
        for (int index = 0; index < team.slots().size(); index++) {
            String starterId = team.starterAt(index);
            if (starterId != null && !team.locked(starterId, now)) {
                points.putIfAbsent(starterId, 0.0);
            }
        }
        return points;
    }

    /**
     * Re-pairs the swaps so a player comes in for one of his own
     * position whenever one is leaving. Two starters on bye both score
     * zero, so strength alone would pair them with the incoming players
     * at random, and "start a tight end over a quarterback" reads wrong
     * even when the totals are right.
     */
    private List<LineupSwap> samePositionFirst(UserWeek team, List<LineupSwap> swaps,
            Map<String, Double> points) {
        List<String> leaving = new ArrayList<>(swaps.stream().map(LineupSwap::sitting).toList());
        Map<String, String> outgoingFor = new LinkedHashMap<>();
        for (LineupSwap swap : swaps) {
            Optional<String> position = team.position(swap.starting());
            leaving.stream()
                    .filter(playerId -> position.isPresent()
                            && team.position(playerId).equals(position))
                    .findFirst()
                    .ifPresent(outgoing -> {
                        outgoingFor.put(swap.starting(), outgoing);
                        leaving.remove(outgoing);
                    });
        }
        List<LineupSwap> paired = new ArrayList<>();
        for (LineupSwap swap : swaps) {
            String incoming = swap.starting();
            String outgoing = outgoingFor.containsKey(incoming)
                    ? outgoingFor.get(incoming)
                    : leaving.removeFirst();
            paired.add(new LineupSwap(incoming, outgoing,
                    points.get(incoming) - points.get(outgoing)));
        }
        return paired;
    }

    /** True when a slot's starter can no longer be taken out. */
    private boolean starterLocked(UserWeek team, int index, Instant now) {
        String starterId = team.starterAt(index);
        return starterId != null && team.locked(starterId, now);
    }

    /** Says so when a player in the swap is a certain zero. */
    private void addZeroNote(UserWeek team, String playerId, List<String> notes) {
        if (playerId == null) {
            return;
        }
        PlayerHealth health = team.health(playerId);
        if (health.rulesOutPlaying()) {
            notes.add("%s is %s and scores zero".formatted(team.name(playerId), health));
        } else if (team.onBye(playerId)) {
            notes.add("%s is on bye and scores zero".formatted(team.name(playerId)));
        }
    }

    private static String aPlayerAt(Optional<String> position) {
        return position.map(known -> "a " + known)
                .orElse("a player whose position I can't tell");
    }

    private SlotLine slotLine(UserWeek team, Instant now, String slotName, String playerId) {
        if (playerId == null) {
            return new SlotLine(slotName, null, null, null, points(0.0), "empty slot");
        }
        return new SlotLine(
                slotName,
                team.name(playerId),
                team.position(playerId).orElse(null),
                team.team(playerId),
                team.projection(playerId),
                note(team, now, playerId));
    }

    /** What stops this player from scoring, or nothing to say. */
    private String note(UserWeek team, Instant now, String playerId) {
        PlayerHealth health = team.health(playerId);
        if (health.rulesOutPlaying()) {
            return CANNOT_PLAY + health;
        }
        if (team.onBye(playerId)) {
            return ON_BYE;
        }
        if (team.locked(playerId, now)) {
            return LOCKED;
        }
        if (health.isWorseThan(PlayerHealth.ACTIVE)) {
            return health.name().toLowerCase(Locale.ROOT);
        }
        return null;
    }

    /** The points this player contributes to a lineup total as set. */
    private double slotPoints(UserWeek team, String playerId) {
        if (playerId == null || !team.canPlay(playerId)) {
            return 0.0;
        }
        return team.points(playerId).orElse(0.0);
    }

    private double lineupTotal(UserWeek team, Iterable<String> playerIds) {
        double total = 0.0;
        for (String playerId : playerIds) {
            total += slotPoints(team, playerId);
        }
        return total;
    }

    private String slotOf(List<Slot> slots, Map<Integer, String> lineup, String playerId) {
        return lineup.entrySet().stream()
                .filter(entry -> entry.getValue().equals(playerId))
                .map(entry -> slots.get(entry.getKey()).name())
                .findFirst()
                .orElse(null);
    }

    /**
     * Matches what the user typed against their own roster. The lineup
     * tools only ever move a player the user already has, so the roster
     * is the right candidate set here - a directory-wide match would
     * offer players he cannot start.
     */
    private List<String> resolve(UserWeek team, String reference) {
        return NameMatch.resolve(reference, team.roster().players(),
                team.roster().playerNames()::get);
    }

    private String describeNoMatch(UserWeek team, String reference, List<String> matches) {
        if (matches.isEmpty()) {
            return "no player on your roster matches \"%s\"".formatted(reference);
        }
        return "\"%s\" matches more than one of your players: %s".formatted(reference,
                matches.stream().map(team::name).toList());
    }

    private static String points(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static String signed(double value) {
        return String.format(Locale.ROOT, "%+.1f", value);
    }
}
