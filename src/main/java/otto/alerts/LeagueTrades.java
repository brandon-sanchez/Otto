package otto.alerts;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import otto.events.DiffKind;
import otto.events.Event;
import otto.snapshot.SnapshotDiffer;
import otto.trade.LeagueTrade;

/**
 * Reads a trade back out of the Event Log: one Snapshot Diff event per
 * player or pick it moved, all sharing one transaction id.
 */
final class LeagueTrades {

    private LeagueTrades() {
    }

    /**
     * Returns the trade with the given transaction id among the events,
     * or empty when no event records it.
     *
     * @param user the user's manager name, whose team a message lists
     *        first; empty when the user is in no team, which lists the
     *        teams in the order the trade names them
     */
    static Optional<LeagueTrade> read(List<Event> events, String transactionId,
            Optional<String> user) {
        List<Event> moved = events.stream()
                .filter(event -> DiffKind.of(event) == DiffKind.TRADE)
                .filter(event -> transactionId.equals(event.facts().get("transactionId")))
                .toList();
        return moved.isEmpty() ? Optional.empty() : Optional.of(of(moved, user));
    }

    /** Returns the trade the events record, which must all share one transaction. */
    static LeagueTrade of(List<Event> moved, Optional<String> user) {
        Set<String> managers = new LinkedHashSet<>();
        List<LeagueTrade.Move> moves = new ArrayList<>();
        for (Event event : moved) {
            Map<String, String> facts = event.facts();
            String to = facts.getOrDefault("toManager", "");
            String from = facts.getOrDefault("fromManager", "");
            managers.add(to);
            managers.add(from);
            moves.add(new LeagueTrade.Move(piece(facts), from, to));
        }
        managers.remove("");
        List<String> ordered = new ArrayList<>();
        user.filter(managers::contains).ifPresent(ordered::add);
        managers.stream().filter(manager -> !ordered.contains(manager)).forEach(ordered::add);
        return new LeagueTrade(ordered, moves);
    }

    private static LeagueTrade.Piece piece(Map<String, String> facts) {
        String season = facts.get(SnapshotDiffer.PICK_SEASON);
        if (season != null && season.matches("\\d{4}")) {
            return new LeagueTrade.Pick(Integer.parseInt(season),
                    Integer.parseInt(facts.getOrDefault(SnapshotDiffer.PICK_ROUND, "0")),
                    Integer.parseInt(facts.getOrDefault(SnapshotDiffer.PICK_ORIGINAL_ROSTER, "0")),
                    facts.getOrDefault(SnapshotDiffer.PICK_ORIGINAL_MANAGER, ""));
        }
        String playerId = facts.getOrDefault("playerId", "");
        return new LeagueTrade.Player(playerId, facts.getOrDefault("player", playerId),
                facts.getOrDefault("position", ""));
    }
}
