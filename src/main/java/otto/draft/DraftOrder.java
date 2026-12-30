package otto.draft;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.springframework.stereotype.Component;

import otto.market.MarketFormat;

/** Puts players in the order drafts take them. */
@Component
class DraftOrder {

    private final DraftPositionFeed positions;

    DraftOrder(DraftPositionFeed positions) {
        this.positions = positions;
    }

    /**
     * @param players each with his turn
     * @param known true when the order comes from real drafts, false when it
     *        is guessed from what the players are worth
     */
    record Ordered(List<Prospect> players, boolean known) {
    }

    /**
     * Gives each player his turn, by where Sleeper drafts in this format take
     * him. The most valuable go first when Sleeper has fewer than half of the
     * players, which is too few to put them in order, and among the ones it
     * doesn't have.
     */
    Ordered of(List<Prospect> players, String season, MarketFormat format, Instant now) {
        Map<Prospect, Double> averages = new HashMap<>();
        positions.read(season, now).ifPresent(known -> players.forEach(player ->
                player.playerId().flatMap(id -> known.of(id, DraftPositions.League.of(format)))
                        .ifPresent(average -> averages.put(player, average))));
        boolean known = !averages.isEmpty() && averages.size() * 2 >= players.size();
        List<Prospect> ordered = players.stream()
                .sorted(Comparator.comparingDouble((Prospect player) -> known
                        ? averages.getOrDefault(player, Double.MAX_VALUE) : 0)
                        .thenComparing(Comparator.comparingInt(Prospect::value).reversed()))
                .toList();
        return new Ordered(IntStream.range(0, ordered.size())
                .mapToObj(index -> ordered.get(index).withTurn(index + 1)).toList(), known);
    }
}
