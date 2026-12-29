package otto.model;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import otto.traces.TokenUse;

import static org.assertj.core.api.Assertions.assertThat;

class ModelPricesTest {

    private static final TokenUse USAGE =
            new TokenUse(100_000L, 40_000L, null, 10_000L, null);

    @Test
    void aCallKeepsThePriceOfItsOwnDay() {
        assertThat(ModelPrices.cost("gemini-3.8-flash", LocalDate.parse("2026-12-31"),
                USAGE)).hasValueSatisfying(cost -> {
                    assertThat(cost.usd()).isEqualByComparingTo("0.0855");
                    assertThat(cost.pricesFrom()).isEqualTo(LocalDate.parse("2026-12-29"));
                });
        assertThat(ModelPrices.cost("gemini-3.8-flash", LocalDate.parse("2027-01-01"),
                USAGE)).hasValueSatisfying(cost ->
                    assertThat(cost.usd()).isEqualByComparingTo("0.171"));
    }

    @Test
    void anUnknownPriceOrCountGivesNoCost() {
        LocalDate day = LocalDate.parse("2027-01-01");

        assertThat(ModelPrices.cost("some-new-model", day, USAGE)).isEmpty();
        assertThat(ModelPrices.cost("gpt-5.6-luna", day, TokenUse.UNKNOWN)).isEmpty();
        assertThat(ModelPrices.cost("gpt-5.6-luna", day,
                new TokenUse(300_000L, null, null, 10L, null)))
                .as("a long prompt can be charged more").isEmpty();
        assertThat(ModelPrices.cost("gpt-5.6-luna", LocalDate.parse("2026-01-01"),
                USAGE)).as("before the first known price").isEmpty();
    }
}
