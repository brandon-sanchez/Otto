package otto.sleeper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import otto.sleeper.UpcomingDraft.Order;

import static org.assertj.core.api.Assertions.assertThat;

/** A four-team, four-round draft where the team in slot 1 has roster id 1, and so on. */
class UpcomingDraftTest {

    private static UpcomingDraft draft(Order order, int reversalRound,
            List<SleeperAdapter.TradedPick> traded, int... made) {
        return new UpcomingDraft("2027", order, 4, 4, reversalRound, true,
                IntStream.rangeClosed(1, 4).boxed()
                        .collect(Collectors.toMap(Function.identity(), Function.identity())),
                traded, IntStream.of(made)
                        .mapToObj(pick -> new SleeperDrafts.Pick("p" + pick, 0, 1, pick, false,
                                Optional.empty()))
                        .toList());
    }

    @Test
    void aSnakeDraftTurnsAroundEveryRound() {
        assertThat(draft(Order.SNAKE, 0, List.of()).openPicksOf(1)).containsExactly(1, 8, 9, 16);
    }

    @Test
    void aThirdRoundReversalStartsTheThirdRoundWithTheTeamThatStartedTheSecond() {
        assertThat(draft(Order.SNAKE, 3, List.of()).openPicksOf(4)).containsExactly(4, 5, 9, 16);
    }

    @Test
    void aLinearDraftKeepsItsOrder() {
        assertThat(draft(Order.LINEAR, 0, List.of()).openPicksOf(2))
                .containsExactly(2, 6, 10, 14);
    }

    @Test
    void aTradedPickBelongsToWhoeverHoldsIt() {
        UpcomingDraft draft = draft(Order.LINEAR, 0, List.of(
                new SleeperAdapter.TradedPick("2027", 1, 3, 2),
                new SleeperAdapter.TradedPick("2028", 1, 4, 2)));

        assertThat(draft.openPicksOf(2)).containsExactly(2, 3, 6, 10, 14);
        assertThat(draft.openPicksOf(3)).containsExactly(7, 11, 15);
    }

    @Test
    void aMadePickIsNoLongerOpen() {
        UpcomingDraft draft = draft(Order.LINEAR, 0, List.of(), 1, 2, 4);

        assertThat(draft.onTheClock()).hasValue(3);
        assertThat(draft.openPicksOf(2)).containsExactly(6, 10, 14);
    }

    @Test
    void nobodyHasAPlaceBeforeTheOrderIsSet() {
        UpcomingDraft draft = new UpcomingDraft("2027", Order.LINEAR, 4, 4, 0, true, Map.of(),
                List.of(), List.of());

        assertThat(draft.orderSet()).isFalse();
        assertThat(draft.openPicksOf(1)).isEmpty();
    }
}
