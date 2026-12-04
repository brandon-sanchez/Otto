package otto.alerts;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import otto.advice.Prose;
import otto.advice.Sha256;
import otto.delivery.DeliveryBasis;
import otto.events.Event;
import otto.format.TelegramHtml;
import otto.league.LeagueWeek;
import otto.snapshot.RosterSnapshot;
import otto.trade.LeagueTrade;
import otto.trade.TradeCalculator;

/**
 * Writes the Alert for a trade in the league. Code writes who receives
 * what and what a trade calculator says about it, so those never depend
 * on a model. A few checked sentences on why the trade makes sense for
 * each team go under them when {@link TradeReasoning} has any; without
 * them the code-written part goes out alone.
 */
@Component
class TradeAlert {

    private static final Logger log = LoggerFactory.getLogger(TradeAlert.class);

    private final TradeCalculator calculator;
    private final TradeReasoning reasoning;

    TradeAlert(TradeCalculator calculator, TradeReasoning reasoning) {
        this.calculator = calculator;
        this.reasoning = reasoning;
    }

    /**
     * Returns the Alert text for one trade candidate. The trade is priced
     * now, so a retry under changed market values is a new delivery; the
     * reasoning is written only when the text is composed.
     *
     * <p>Side effects: the market value reads, and when the text is
     * composed, those of {@link TradeReasoning#explain}.
     *
     * @param keys the Alert keys the text covers
     * @param events the Snapshot Diff events the candidate was detected
     *        from, which record every piece of the trade
     */
    AlertText text(List<String> keys, AlertCandidate candidate, List<Event> events,
            LeagueWeek league, Instant now) {
        String transactionId = candidate.facts().get("transactionId");
        LeagueTrade trade = LeagueTrades.read(events, transactionId,
                        league.userRoster().map(RosterSnapshot::manager))
                .orElseThrow(() -> new IllegalStateException(
                        "No trade event records transaction " + transactionId));
        String summary = summary(trade, calculator.price(league, trade, now));
        return new AlertText.Written(DeliveryBasis.of(Sha256.hex(summary)).plus(keys),
                () -> withReasoning(summary, league, trade, transactionId, now));
    }

    /**
     * The summary with the reasoning under it. The summary is the Alert,
     * so a failure while writing the reasoning sends the summary alone
     * rather than nothing.
     */
    private String withReasoning(String summary, LeagueWeek league, LeagueTrade trade,
            String transactionId, Instant now) {
        try {
            return reasoning.explain(league, trade, transactionId, now)
                    .map(why -> summary + "\n\n" + why)
                    .orElse(summary);
        } catch (RuntimeException e) {
            log.warn("Could not write the reasoning for trade {}, sending the summary alone",
                    transactionId, e);
            return summary;
        }
    }

    /**
     * Returns the code-written part of the Alert: each manager and what
     * they receive, then the trade calculator's line.
     */
    static String summary(LeagueTrade trade, TradeCalculator.Calculation calculation) {
        List<String> sections = new ArrayList<>();
        for (String manager : trade.managers()) {
            List<LeagueTrade.Piece> received = trade.receivedBy(manager);
            sections.add(received.isEmpty()
                    ? "%s receives nothing".formatted(TelegramHtml.bold(manager))
                    : "%s receives:\n%s".formatted(TelegramHtml.bold(manager), received.stream()
                            .map(piece -> "• " + TelegramHtml.escape(name(trade, piece)))
                            .collect(Collectors.joining("\n"))));
        }
        sections.add(calculatorLine(calculation));
        return String.join("\n\n", sections);
    }

    /**
     * Names a piece. A pick that changed hands before this trade says
     * whose it was, because a manager reads "2027 1st-round pick" as the
     * sender's own.
     */
    private static String name(LeagueTrade trade, LeagueTrade.Piece piece) {
        if (piece instanceof LeagueTrade.Pick pick && !pick.originalManager().isBlank()
                && !trade.sender(piece).map(pick.originalManager()::equals).orElse(true)) {
            return "%s, originally %s's".formatted(pick.name(), pick.originalManager());
        }
        return piece.name();
    }

    private static String calculatorLine(TradeCalculator.Calculation calculation) {
        boolean twoTeams = calculation.sides().size() == 2;
        return switch (calculation.verdict()) {
            case TradeCalculator.Verdict.Unpriced unpriced ->
                "Trade calculator has no value for %s, so it can't say who the trade favors"
                        .formatted(TelegramHtml.escape(Prose.listed(unpriced.pieces())));
            case TradeCalculator.Verdict.Even _ -> twoTeams
                    ? "Trade calculator says it's about even (%s vs %s)".formatted(
                            number(calculation.sides().getFirst().received()),
                            number(calculation.sides().getFirst().sent()))
                    : "Trade calculator says it's about even for every team";
            case TradeCalculator.Verdict.Favors favors -> {
                TradeCalculator.Side side = favors.side();
                yield "Trade calculator favors %s by %s (%s%s vs %s%s)".formatted(
                        TelegramHtml.bold(side.manager()),
                        TelegramHtml.bold("+" + number(side.net())),
                        number(side.received()), twoTeams ? "" : " received",
                        number(side.sent()), twoTeams ? "" : " sent");
            }
        };
    }

    private static String number(int value) {
        return String.format(Locale.US, "%,d", value);
    }
}
