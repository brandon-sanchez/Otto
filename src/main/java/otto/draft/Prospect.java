package otto.draft;

import java.util.Optional;

/**
 * One player a draft could still take.
 *
 * @param playerId his Sleeper id; empty for a college player Sleeper doesn't
 *        list yet
 * @param value what people pay for him in trades, in the league's format
 * @param nflRound the round the NFL drafted him in; empty before that draft
 *        and for a player who went undrafted
 * @param turn his place in the order players still to go usually go in, so 9
 *        for the one eight others usually go before; 0 until
 *        {@link DraftOrder} gives him one
 */
record Prospect(Optional<String> playerId, String name, String position, int value,
        Optional<Integer> nflRound, int turn) {

    Prospect withTurn(int turn) {
        return new Prospect(playerId, name, position, value, nflRound, turn);
    }
}
