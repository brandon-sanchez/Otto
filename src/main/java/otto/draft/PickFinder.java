package otto.draft;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.BiFunction;

import otto.advice.Ordinal;
import otto.market.DraftPick;
import otto.sleeper.SourceResult;
import otto.sleeper.UpcomingDraft;
import otto.trade.LeaguePicks;

/**
 * Works out which pick a question is about.
 *
 * @param draft the league's draft, empty until the league makes one
 * @param rosterId the user's team
 * @param held the user's picks before the draft has an order
 */
record PickFinder(PickGrid grid, Optional<UpcomingDraft> draft, int rosterId,
        LeaguePicks.Held held) {

    private static final int ROUNDS_WHEN_UNKNOWN = 7;

    private sealed interface Found {

        /** @param next the user's next pick after this one */
        record Pick(PickAnswer.Spot spot, OptionalInt next) implements Found {
        }

        record Reply(DraftNote reply) implements Found {
        }

        /** @param reason why the user's words name no pick */
        record Unreadable(String reason) implements Found {
        }
    }

    /**
     * Answers a question about the pick it names, or says why it can't.
     *
     * @param asked the pick in the user's words, empty for his next one
     * @param advise writes the answer from the pick and the user's next one
     * @return the answer, or unavailable when the words name no pick
     */
    SourceResult<DraftNote> answer(Optional<String> asked,
            BiFunction<PickAnswer.Spot, OptionalInt, DraftNote> advise) {
        return switch (find(asked)) {
            case Found.Pick(PickAnswer.Spot spot, OptionalInt next) ->
                    new SourceResult.Ok<>(advise.apply(spot, next));
            case Found.Reply(DraftNote reply) -> new SourceResult.Ok<>(reply);
            case Found.Unreadable(String reason) ->
                    new SourceResult.Unavailable<>("question", reason);
        };
    }

    private Found find(Optional<String> asked) {
        int rounds = grid.rounds() == 0 ? ROUNDS_WHEN_UNKNOWN : grid.rounds();
        return switch (PickWords.read(asked.orElse(""), rounds)) {
            case PickWords.Named.Next _ -> ownNext();
            case PickWords.Named.Overall(int number) -> grid.holds(number)
                    ? numbered(number, " at " + grid.label(number))
                    : new Found.Reply(DraftReplies.noSuchPick("pick " + number, grid));
            case PickWords.Named.Placed(int round, int place) -> round >= 1 && place >= 1
                    && place <= grid.teams() && grid.holds(grid.number(round, place))
                    ? numbered(grid.number(round, place), "")
                    : new Found.Reply(DraftReplies.noSuchPick(
                            "%d.%02d".formatted(round, place), grid));
            case PickWords.Named.InRound(int round, Optional<DraftPick.Slot> slot) ->
                    own(round, slot);
            case PickWords.Named.Unclear _ -> new Found.Unreadable(
                    "I can't tell which pick that is. Write it like 1.05");
        };
    }

    private Found numbered(int pick, String named) {
        return grid.used().contains(pick) ? new Found.Reply(DraftReplies.pickGone(grid.label(pick)))
                : new Found.Pick(new PickAnswer.Spot(pick, named, ""), after(pick));
    }

    private Found ownNext() {
        if (draft.filter(UpcomingDraft::orderSet).isPresent()) {
            List<Integer> open = draft.get().openPicksOf(rosterId);
            return open.isEmpty() ? new Found.Reply(DraftReplies.noPicks(draft.get().made()
                            .stream().anyMatch(pick -> pick.rosterId() == rosterId)))
                    : new Found.Pick(new PickAnswer.Spot(open.getFirst(),
                            " at " + grid.label(open.getFirst()), ""), after(open.getFirst()));
        }
        return held.picks().stream().min(Comparator.comparingInt(DraftPick::round)
                        .thenComparing(pick -> pick.slot().orElse(DraftPick.Slot.MID)))
                .<Found>map(pick -> guessed(pick.round(), pick.slot(), " with your " + words(pick)))
                .orElseGet(() -> new Found.Reply(DraftReplies.noPicks(false)));
    }

    private Found own(int round, Optional<DraftPick.Slot> slot) {
        if (round < 1 || !grid.holds(grid.number(round, 1))) {
            return new Found.Reply(DraftReplies.noSuchPick("round " + round, grid));
        }
        if (draft.filter(UpcomingDraft::orderSet).isPresent()) {
            return draft.get().openPicksOf(rosterId).stream()
                    .filter(pick -> (pick - 1) / grid.teams() + 1 == round)
                    .filter(pick -> slot.isEmpty() || slot.equals(slot(pick)))
                    .findFirst()
                    .<Found>map(pick -> new Found.Pick(new PickAnswer.Spot(pick,
                            " at " + grid.label(pick), ""), after(pick)))
                    .orElseGet(() -> somebodyElses(middlePickOf(round, slot)));
        }
        Optional<DraftPick> his = held.picks().stream().filter(pick -> pick.round() == round)
                .filter(pick -> slot.isEmpty() || pick.slot().isEmpty()
                        || slot.equals(pick.slot())).findFirst();
        boolean unknown = grid.rounds() == 0 && round > LeaguePicks.FALLBACK_ROUNDS;
        return his.isPresent() || unknown
                ? guessed(round, slot.or(() -> his.flatMap(DraftPick::slot)), "")
                : somebodyElses(middlePickOf(round, slot));
    }

    private Found somebodyElses(int pick) {
        return grid.used().contains(pick) ? numbered(pick, "")
                : new Found.Pick(new PickAnswer.Spot(pick, "", DraftReplies.notYours(
                        grid.label(pick))), after(pick));
    }

    private Optional<DraftPick.Slot> slot(int pick) {
        int place = (pick - 1) % grid.teams() + 1;
        int third = grid.teams() / 3;
        return Optional.of(place <= third ? DraftPick.Slot.EARLY
                : place > grid.teams() - third ? DraftPick.Slot.LATE : DraftPick.Slot.MID);
    }

    private Found guessed(int round, Optional<DraftPick.Slot> slot, String named) {
        int number = middlePickOf(round, slot);
        return new Found.Pick(new PickAnswer.Spot(number, named, DraftReplies.guessedPlace(
                grid.label(number), slot.isPresent(), held.tradesKnown())),
                OptionalInt.empty());
    }

    private int middlePickOf(int round, Optional<DraftPick.Slot> slot) {
        int third = grid.teams() / 3;
        return grid.number(round, slot.map(place -> switch (place) {
            case EARLY -> (third + 1) / 2;
            case MID -> (grid.teams() + 1) / 2;
            case LATE -> grid.teams() - third / 2;
        }).orElse((grid.teams() + 1) / 2));
    }

    private OptionalInt after(int pick) {
        return draft.stream().flatMap(each -> each.openPicksOf(rosterId).stream())
                .mapToInt(Integer::intValue).filter(each -> each > pick).findFirst();
    }

    /** Returns a pick the way people say it, such as "early 1st". */
    static String words(DraftPick pick) {
        return pick.slot().map(slot -> slot.name().toLowerCase() + " ").orElse("")
                + Ordinal.of(pick.round());
    }
}
