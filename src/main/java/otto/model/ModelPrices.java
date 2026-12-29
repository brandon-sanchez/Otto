package otto.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import otto.traces.TokenUse;

/**
 * What each model costs, from the providers' price pages, in US dollars
 * per million tokens. A price change is a new line with its first day,
 * so an older call keeps the price it was charged.
 */
final class ModelPrices {

    private static final List<Price> PRICES = List.of(
            new Price("gpt-5.6-luna", "2026-12-29", "0.20", "0.02", "0.25", "1.20"),
            new Price("claude-sonnet-5-5", "2026-12-29", "2", "0.10", "2.50", "10"),
            new Price("gemini-3.8-flash", "2026-12-29", "0.75", "0.075", "0.75", "3.75"),
            new Price("gemini-3.8-flash", "2027-01-01", "1.50", "0.15", "1.50", "7.50"));

    /** Above about this many input tokens some models charge more, so no cost is given. */
    private static final long LARGEST_PRICED_INPUT = 200_000;

    private static final int DECIMALS = 8;

    private ModelPrices() {
    }

    private record Price(String model, LocalDate from, BigDecimal input, BigDecimal cacheRead,
            BigDecimal cacheWrite, BigDecimal output) {

        Price(String model, String from, String input, String cacheRead, String cacheWrite,
                String output) {
            this(model, LocalDate.parse(from), new BigDecimal(input), new BigDecimal(cacheRead),
                    new BigDecimal(cacheWrite), new BigDecimal(output));
        }
    }

    /**
     * What one call cost.
     *
     * @param pricesFrom the day the prices used took effect
     */
    record Cost(BigDecimal usd, LocalDate pricesFrom) {
    }

    /**
     * Returns the cost of a call to {@code model} on {@code day}, or
     * empty when its token counts are unknown, the model has no price
     * here for that day, or the input is large enough to be charged more.
     */
    static Optional<Cost> cost(String model, LocalDate day, TokenUse usage) {
        if (usage.input() == null || usage.output() == null
                || usage.input() > LARGEST_PRICED_INPUT) {
            return Optional.empty();
        }
        return PRICES.stream()
                .filter(price -> price.model().equals(model) && !day.isBefore(price.from()))
                .max(Comparator.comparing(Price::from))
                .map(price -> new Cost(usd(price, usage), price.from()));
    }

    private static BigDecimal usd(Price price, TokenUse usage) {
        long read = count(usage.cacheRead());
        long written = count(usage.cacheWrite());
        return price.input().multiply(BigDecimal.valueOf(usage.input() - read - written))
                .add(price.cacheRead().multiply(BigDecimal.valueOf(read)))
                .add(price.cacheWrite().multiply(BigDecimal.valueOf(written)))
                .add(price.output().multiply(BigDecimal.valueOf(usage.output())))
                .movePointLeft(6)
                .setScale(DECIMALS, RoundingMode.HALF_UP)
                .stripTrailingZeros();
    }

    private static long count(Long tokens) {
        return tokens == null ? 0 : tokens;
    }
}
