package otto.trade;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import otto.league.LeagueWeek;
import otto.market.DraftPick;
import otto.market.MarketQuote;
import otto.market.MarketValuation;
import otto.sleeper.SourceResult;

/**
 * Prices a trade that already happened the way a trade calculator does:
 * each piece at market value in the league's format, summed for what each
 * team received and what it sent away. A pick is placed early, mid or
 * late in its round by the standing of the team it was issued to.
 */
@Component
public class TradeCalculator {

    private final MarketValuation valuation;
    private final LeaguePicks picks;

    TradeCalculator(MarketValuation valuation, LeaguePicks picks) {
        this.valuation = valuation;
        this.picks = picks;
    }

    /**
     * One team's side of the trade at market value.
     *
     * @param received the market value of everything the team received
     * @param sent the market value of everything it sent away
     */
    public record Side(String manager, int received, int sent) {

        /** Returns what the team gained: what it received less what it sent. */
        public int net() {
            return received - sent;
        }
    }

    /** What the calculator says about the trade. */
    public sealed interface Verdict {

        /** The trade leans toward one team by more than the even margin. */
        record Favors(Side side) implements Verdict {
        }

        /** Every team received within {@link VerdictBand#EVEN_BAND} percent of what it sent. */
        record Even() implements Verdict {
        }

        /**
         * At least one piece has no market value, so no team can be said
         * to come out ahead.
         *
         * @param pieces the names of the pieces with no value
         */
        record Unpriced(List<String> pieces) implements Verdict {

            public Unpriced {
                pieces = List.copyOf(pieces);
            }
        }
    }

    /**
     * The trade at market value.
     *
     * @param sides every team's totals, in the order the trade lists the
     *        managers
     */
    public record Calculation(List<Side> sides, Verdict verdict) {

        public Calculation {
            sides = List.copyOf(sides);
        }
    }

    /**
     * Prices every piece of the trade.
     *
     * <p>Side effects: the market value reads, which go to FantasyCalc or
     * DynastyProcess when the day's values are not cached.
     */
    public Calculation price(LeagueWeek league, LeagueTrade trade, Instant now) {
        Map<LeagueTrade.Piece, Integer> values = new LinkedHashMap<>();
        List<String> unpriced = new ArrayList<>();
        for (LeagueTrade.Move move : trade.moves()) {
            quote(league, move.piece(), now).ifPresentOrElse(
                    value -> values.put(move.piece(), value),
                    () -> unpriced.add(move.piece().name()));
        }
        List<Side> sides = trade.managers().stream()
                .map(manager -> new Side(manager, total(trade.receivedBy(manager), values),
                        total(trade.sentBy(manager), values)))
                .toList();
        return new Calculation(sides, verdict(sides, unpriced));
    }

    private static Verdict verdict(List<Side> sides, List<String> unpriced) {
        if (!unpriced.isEmpty()) {
            return new Verdict.Unpriced(unpriced);
        }
        boolean even = sides.stream().allMatch(side ->
                VerdictBand.EVEN.equals(VerdictBand.of(side.received(), side.sent()).verdict()));
        if (even) {
            return new Verdict.Even();
        }
        return new Verdict.Favors(sides.stream().max(Comparator.comparingInt(Side::net))
                .orElseThrow());
    }

    private static int total(List<LeagueTrade.Piece> pieces,
            Map<LeagueTrade.Piece, Integer> values) {
        return pieces.stream().mapToInt(piece -> values.getOrDefault(piece, 0)).sum();
    }

    private Optional<Integer> quote(LeagueWeek league, LeagueTrade.Piece piece, Instant now) {
        return switch (piece) {
            case LeagueTrade.Player player -> value(valuation.quote(league.league(),
                    league.rosters(),
                    new MarketValuation.Subject.Player(player.playerId(), player.name()), now));
            case LeagueTrade.Pick pick -> value(picks.quoteIssuedTo(league,
                    new DraftPick(pick.season(), pick.round(), Optional.empty()),
                    pick.originalRosterId(), now));
            case LeagueTrade.Faab _ -> Optional.empty();
        };
    }

    private static Optional<Integer> value(SourceResult<MarketQuote> quote) {
        return switch (quote) {
            case SourceResult.Ok<MarketQuote> ok -> Optional.of(ok.value().value());
            case SourceResult.Unavailable<MarketQuote> _ -> Optional.empty();
        };
    }
}
