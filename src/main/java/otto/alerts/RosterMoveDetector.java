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
        return move.swap() == null ? Map.of(RosterMove.WHY_FACT, move.why())
                : Map.of(RosterMove.WHY_FACT, move.why(),
                        BenchEdgeDetector.BENCH_ID, move.swap().starting(),
                        BenchEdgeDetector.STARTER_ID, move.swap().sitting());
    }
}
