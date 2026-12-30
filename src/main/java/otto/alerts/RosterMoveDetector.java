package otto.alerts;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import otto.league.LeagueWeek;
import otto.moves.Outlooks;
import otto.moves.RosterMove;
import otto.moves.RosterMoves;
import otto.snapshot.RosterSnapshot;

@Component
class RosterMoveDetector {

    /** The fact holding the key of the bench edge that asks for the same swap. */
    static final String SWAP_KEY = "swapKey";

    /** The fact holding how the key of any bench edge that starts the same player begins. */
    static final String STARTS_KEY = "startsKey";

    /** The fact holding the index of the starting slot the message fills. */
    static final String FILLS_SLOT = "fillsSlot";

    /** The fact holding the week and the player whose lineup place the message settles. */
    static final String REPLACES_KEY = "replacesKey";

    private final RosterMoves moves;
    private final Outlooks outlooks;

    RosterMoveDetector(RosterMoves moves, Outlooks outlooks) {
        this.moves = moves;
        this.outlooks = outlooks;
    }

    /**
     * Returns a candidate for each move {@link RosterMoves#affecting} and
     * {@link Outlooks#affecting} find, with their side effects.
     */
    List<AlertCandidate> detect(LeagueWeek league, RosterSnapshot roster, Instant now) {
        return Stream.concat(moves.affecting(league, roster, now).stream(),
                        outlooks.affecting(league, roster, now).stream())
                .map(move -> candidate(move, league))
                .toList();
    }

    /** Returns only the moves that matter while no games are played. */
    List<AlertCandidate> detectOffseason(LeagueWeek league, RosterSnapshot roster, Instant now) {
        return outlooks.affecting(league, roster, now).stream()
                .map(move -> candidate(move, league))
                .toList();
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
