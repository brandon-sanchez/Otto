package otto.sleeper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * A league's draft that isn't over: one still to start, or one going on.
 *
 * <p>Picks are numbered from 1 across the whole draft.
 *
 * @param season the season it stocks, such as "2027"
 * @param reversalRound the round a snake draft turns around a second time in,
 *        so rounds from it on run the other way; 0 when it never does
 * @param rookiesOnly true when the commissioner limited it to rookies
 * @param rosterBySlot which team drafts from each slot; empty until the
 *        league sets the draft order
 * @param traded the picks of this draft that have changed hands
 * @param made every pick made so far, kept players included
 */
public record UpcomingDraft(String season, Order order, int teams, int rounds,
        int reversalRound, boolean rookiesOnly, Map<Integer, Integer> rosterBySlot,
        List<SleeperAdapter.TradedPick> traded, List<SleeperDrafts.Pick> made) {

    public UpcomingDraft {
        rosterBySlot = Map.copyOf(rosterBySlot);
        traded = List.copyOf(traded);
        made = List.copyOf(made);
    }

    /** How the picks go around the teams. */
    public enum Order {
        /** The order turns around every round. */
        SNAKE,
        /** The same order every round. */
        LINEAR,
        /** Bids, with no picks to hold. */
        AUCTION
    }

    public int picks() {
        return teams * rounds;
    }

    public boolean orderSet() {
        return rosterBySlot.size() == teams;
    }

    /** Returns the players already picked, kept players included. */
    public Set<String> taken() {
        return made.stream().map(SleeperDrafts.Pick::playerId).collect(Collectors.toSet());
    }

    public boolean isMade(int pick) {
        return made.stream().anyMatch(each -> each.pickNumber() == pick);
    }

    /** Returns the next pick to be made, or empty when every pick has been. */
    public OptionalInt onTheClock() {
        return IntStream.rangeClosed(1, picks()).filter(pick -> !isMade(pick)).findFirst();
    }

    /**
     * Returns the picks a team still has to make, in order; empty until the
     * league sets the draft order.
     */
    public List<Integer> openPicksOf(int rosterId) {
        return IntStream.rangeClosed(1, picks())
                .filter(pick -> !isMade(pick) && owner(pick).equals(Optional.of(rosterId)))
                .boxed().toList();
    }

    private Optional<Integer> owner(int pick) {
        int round = (pick - 1) / teams + 1;
        int place = (pick - 1) % teams + 1;
        return Optional.ofNullable(rosterBySlot.get(reversed(round) ? teams + 1 - place : place))
                .map(original -> traded.stream()
                        .filter(each -> each.season().equals(season) && each.round() == round
                                && each.originalRosterId() == original)
                        .map(SleeperAdapter.TradedPick::ownerRosterId)
                        .findFirst().orElse(original));
    }

    private boolean reversed(int round) {
        boolean even = round % 2 == 0;
        return order == Order.SNAKE
                && (reversalRound > 0 && round >= reversalRound ? !even : even);
    }
}
