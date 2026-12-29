package otto.alerts;

import java.time.Instant;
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
                .map(RosterMoveDetector::candidate)
                .toList();
    }

    private static AlertCandidate candidate(RosterMove move) {
        return new AlertCandidate(AlertCandidate.Source.ROSTER_MOVE, move.key(), move.playerId(),
                move.team(), new Recommendation(move.playerId(), move.player(),
                        move.message(), Confidence.MEDIUM, List.of(), List.of()),
                facts(move));
    }

    private static Map<String, String> facts(RosterMove move) {
        return move.swap() == null ? Map.of(WHY, move.why())
                : Map.of(WHY, move.why(),
                        BenchEdgeDetector.BENCH_ID, move.swap().starting(),
                        BenchEdgeDetector.STARTER_ID, move.swap().sitting());
    }
}
