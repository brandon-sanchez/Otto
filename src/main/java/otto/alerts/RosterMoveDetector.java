package otto.alerts;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import otto.delivery.AlertDeliveryOutbox;
import otto.injuries.QuestionableStarters;
import otto.league.LeagueWeek;
import otto.moves.Outlooks;
import otto.moves.RosterMove;
import otto.moves.RosterMoves;
import otto.snapshot.RosterSnapshot;

@Component
class RosterMoveDetector {

    private static final Logger log = LoggerFactory.getLogger(RosterMoveDetector.class);

    /** The fact holding the key of the bench edge that asks for the same swap. */
    static final String SWAP_KEY = "swapKey";

    /** The fact holding how the key of any bench edge that starts the same player begins. */
    static final String STARTS_KEY = "startsKey";

    /** The fact holding the index of the starting slot the message fills. */
    static final String FILLS_SLOT = "fillsSlot";

    /** The fact holding the week and the player whose lineup place the message settles. */
    static final String REPLACES_KEY = "replacesKey";

    /** The fact holding the Questionable starter the message finds a backup for. */
    static final String BACKS_UP = "backsUp";

    private static final String DOT = "🟡 ";

    private final RosterMoves moves;
    private final Outlooks outlooks;
    private final QuestionableStarters questionable;
    private final AlertDeliveryOutbox outbox;

    RosterMoveDetector(RosterMoves moves, Outlooks outlooks, QuestionableStarters questionable,
            AlertDeliveryOutbox outbox) {
        this.moves = moves;
        this.outlooks = outlooks;
        this.questionable = questionable;
        this.outbox = outbox;
    }

    /**
     * Returns a candidate for each move {@link RosterMoves#affecting} and
     * {@link Outlooks#affecting} find, and one for each starter who needs
     * a backup from free agency, with their side effects.
     */
    List<AlertCandidate> detect(LeagueWeek league, RosterSnapshot roster, Instant now) {
        Stream<AlertCandidate> affecting = Stream.concat(
                        moves.affecting(league, roster, now).stream(),
                        outlooks.affecting(league, roster, now).stream())
                .map(move -> candidate(move, league));
        return Stream.concat(affecting, backups(league, roster, now)).toList();
    }

    /** Returns only the moves that matter while no games are played. */
    List<AlertCandidate> detectOffseason(LeagueWeek league, RosterSnapshot roster, Instant now) {
        return outlooks.affecting(league, roster, now).stream()
                .map(move -> candidate(move, league))
                .toList();
    }

    private Stream<AlertCandidate> backups(LeagueWeek league, RosterSnapshot roster,
            Instant now) {
        try {
            return needingBackups(league, roster, now);
        } catch (RuntimeException e) {
            log.error("Cannot work out which Questionable starters need a backup", e);
            return Stream.empty();
        }
    }

    private static String backupKey(String week, String playerId) {
        return "late-backup:%s:%s".formatted(week, playerId);
    }

    private Stream<AlertCandidate> needingBackups(LeagueWeek league, RosterSnapshot roster,
            Instant now) {
        return league.week().weekKey().map(week ->
                questionable.needingAPickup(league, roster, playerId -> outbox.alreadySent(
                                "alert:" + backupKey(week, playerId)), now).stream()
                        .map(note -> new AlertCandidate(AlertCandidate.Source.ROSTER_MOVE,
                                backupKey(week, note.playerId()),
                                note.playerId(), roster.playerTeams().get(note.playerId()),
                                new Recommendation(note.playerId(), note.player(),
                                        DOT + note.message(), Confidence.MEDIUM, List.of(),
                                        List.of()),
                                Map.of(RosterMove.WHY_FACT, note.why(), BACKS_UP,
                                        note.playerId())))).orElseGet(Stream::empty);
    }

    private static AlertCandidate candidate(RosterMove move, LeagueWeek league) {
        return new AlertCandidate(AlertCandidate.Source.ROSTER_MOVE, move.key(), move.playerId(),
                move.team(), new Recommendation(move.playerId(), move.player(),
                        move.message(), Confidence.MEDIUM, List.of(), List.of()),
                facts(move, league));
    }

    static String replacesKey(String week, String playerId) {
        return week + ":" + playerId;
    }

    private static Map<String, String> facts(RosterMove move, LeagueWeek league) {
        Map<String, String> facts = new HashMap<>(Map.of(RosterMove.WHY_FACT, move.why()));
        league.week().weekKey().ifPresent(week -> {
            if (move.settled() != null) {
                facts.put(SWAP_KEY, BenchEdgeDetector.key(week, move.settled().starting(),
                        move.settled().sitting()));
            }
            if (move.starts() != null) {
                facts.put(STARTS_KEY, BenchEdgeDetector.key(week, move.starts(), ""));
            }
            if (move.replaces() != null) {
                facts.put(REPLACES_KEY, replacesKey(week, move.replaces()));
            }
        });
        if (move.fillsSlot() != null) {
            facts.put(FILLS_SLOT, String.valueOf(move.fillsSlot()));
        }
        return Map.copyOf(facts);
    }
}
