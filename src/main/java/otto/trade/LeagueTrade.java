package otto.trade;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import otto.market.DraftPick;

/**
 * One completed trade in the league, between two or more teams: every
 * player and rookie pick it moved, and who sent each to whom. Managers
 * are named by their display names, as the Snapshot names them.
 *
 * @param managers every team in the trade, in the order a message lists
 *        them
 * @param moves every piece the trade moved
 */
public record LeagueTrade(List<String> managers, List<Move> moves) {

    public LeagueTrade {
        managers = List.copyOf(managers);
        moves = List.copyOf(moves);
    }

    /** One thing a trade moved. */
    public sealed interface Piece permits Player, Pick, Faab {

        /** Returns the piece as a message names it. */
        String name();
    }

    /**
     * A player the trade moved.
     *
     * @param position his position, such as "TE"; empty when the Player
     *        Directory doesn't know him
     */
    public record Player(String playerId, String name, String position) implements Piece {
    }

    /**
     * A future rookie pick the trade moved.
     *
     * @param originalRosterId the team the pick was issued to, whose
     *        finish sets where it falls in the round
     * @param originalManager that team's manager
     */
    public record Pick(int season, int round, int originalRosterId, String originalManager)
            implements Piece {

        /** Returns the pick as a manager says it, such as "2027 1st-round pick". */
        @Override
        public String name() {
            return new DraftPick(season, round, Optional.empty()).describe();
        }
    }

    /**
     * Free agent bidding money the trade moved. The market prices no FAAB,
     * so a trade that moves it is one a trade calculator can't call.
     *
     * @param amount the dollars, in the league's own budget
     */
    public record Faab(int amount) implements Piece {

        /** Returns the money as a manager says it, such as "$40 FAAB". */
        @Override
        public String name() {
            return "$%d FAAB".formatted(amount);
        }
    }

    /** One piece, sent by one manager to another. */
    public record Move(Piece piece, String from, String to) {
    }

    /** Returns every player the trade moved, in the order it lists them. */
    public List<Player> players() {
        return moves.stream()
                .map(Move::piece)
                .flatMap(piece -> piece instanceof Player player
                        ? Stream.of(player) : Stream.empty())
                .toList();
    }

    /** Returns what the manager receives, in the order the trade lists it. */
    public List<Piece> receivedBy(String manager) {
        return moves.stream().filter(move -> move.to().equals(manager)).map(Move::piece)
                .toList();
    }

    /** Returns what the manager sends away, in the order the trade lists it. */
    public List<Piece> sentBy(String manager) {
        return moves.stream().filter(move -> move.from().equals(manager)).map(Move::piece)
                .toList();
    }

    /** Returns who sent the piece, empty when the trade didn't move it. */
    public Optional<String> sender(Piece piece) {
        return moves.stream().filter(move -> move.piece().equals(piece)).map(Move::from)
                .findFirst();
    }

    /** Returns who received the piece, empty when the trade didn't move it. */
    public Optional<String> receiver(Piece piece) {
        return moves.stream().filter(move -> move.piece().equals(piece)).map(Move::to)
                .findFirst();
    }
}
