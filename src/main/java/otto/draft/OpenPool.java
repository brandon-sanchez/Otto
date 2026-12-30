package otto.draft;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import otto.lineup.PlayerPositions;
import otto.market.MarketDay;
import otto.market.MarketFormat;
import otto.market.MarketValues;
import otto.sleeper.SourceResult;

/** Everyone a draft that isn't limited to rookies can take. */
@Component
class OpenPool {

    private final MarketValues market;
    private final DraftOrder order;

    OpenPool(MarketValues market, DraftOrder order) {
        this.market = market;
        this.order = order;
    }

    /**
     * Returns every player with a value who can still be taken.
     *
     * <p>Side effects: at most one request a day to FantasyCalc and to
     * Sleeper for draft positions.
     *
     * @param taken the players already drafted or kept
     * @param untouched true while nobody has been
     */
    SourceResult<PlayerPool> read(MarketFormat format, String season, Set<String> taken,
            boolean untouched, Instant now) {
        return market.fantasyCalc(format, now).flatMap(listing -> {
            List<Prospect> left = listing.values().players().stream()
                    .filter(player -> PlayerPositions.SKILL.contains(player.position())
                            && player.value() > 0)
                    .filter(player -> player.sleeperId().filter(taken::contains).isEmpty())
                    .map(player -> new Prospect(player.sleeperId(), player.name(),
                            player.position(), player.value(), Optional.empty(), 0))
                    .toList();
            DraftOrder.Ordered ordered = order.of(left, season, format, now);
            return new SourceResult.Ok<>(new PlayerPool(ordered.players(), false, untouched,
                    ordered.known(), false, listing.ageDays()));
        });
    }
}
