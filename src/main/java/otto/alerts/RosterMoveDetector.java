package otto.alerts;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import otto.league.LeagueWeek;
import otto.moves.RosterMove;
import otto.moves.RosterMoves;
import otto.snapshot.RosterSnapshot;

@Component
class RosterMoveDetector {

    /** The fact an Alert records its numbers under, for a user who asks why. */
    static final String WHY = "why";

    /** The fact holding the key of the bench edge that asks for the same swap. */
    static final String SWAP_KEY = "swapKey";

    /** The fact naming the player whose empty slot the message already fills. */
    static final String FILLS_SLOT_OF = "fillsSlotOf";

    private final RosterMoves moves;

    RosterMoveDetector(RosterMoves moves) {
        this.moves = moves;
    }

    /**
     * Returns a candidate for each move {@link RosterMoves#affecting}
     * finds, with its side effects.
     */
    List<AlertCandidate> detect(LeagueWeek league, RosterSnapshot roster, Instant now) {
        return moves.affecting(league, roster, now).stream()
                .map(move -> candidate(move, league))
                .toList();
    }

    private static AlertCandidate candidate(RosterMove move, LeagueWeek league) {
        return new AlertCandidate(AlertCandidate.Source.ROSTER_MOVE, move.key(), move.playerId(),
                move.team(), new Recommendation(move.playerId(), move.player(),
                        move.message(), Confidence.MEDIUM, List.of(), List.of()),
                facts(move, league));
    }

    private static Map<String, String> facts(RosterMove move, LeagueWeek league) {
        Map<String, String> facts = new HashMap<>(Map.of(WHY, move.why()));
        if (move.swap() != null) {
            league.week().weekKey().ifPresent(week -> facts.put(SWAP_KEY, BenchEdgeDetector.key(
                    week, move.swap().starting(), move.swap().sitting())));
        }
        if (move.fillsHisSlot()) {
            facts.put(FILLS_SLOT_OF, move.playerId());
        }
        return Map.copyOf(facts);
    }
}
