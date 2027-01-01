package otto.draft;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import otto.sleeper.LeagueRules;
import otto.sleeper.SleeperDrafts;
import otto.sleeper.UpcomingDraft;

/**
 * How a draft's picks are numbered and written.
 *
 * @param rounds 0 when the league doesn't say
 * @param used the pick numbers already spent on a player, kept players
 *        included
 */
record PickGrid(int teams, int rounds, Set<Integer> used) {

    PickGrid {
        used = Set.copyOf(used);
    }

    /**
     * Numbers the picks of a league's draft, or before it has one, of the
     * rookie draft its settings describe.
     */
    static PickGrid of(Optional<UpcomingDraft> draft, LeagueRules rules) {
        return draft.map(each -> new PickGrid(each.teams(), each.rounds(), each.made().stream()
                        .map(SleeperDrafts.Pick::pickNumber).collect(Collectors.toSet())))
                .orElseGet(() -> new PickGrid(rules.teams().orElseThrow(),
                        rules.draftRounds().orElse(0), Set.of()));
    }

    /** Returns a pick the way people say it, such as "1.05" for the fifth pick. */
    String label(int pick) {
        return "%d.%02d".formatted((pick - 1) / teams + 1, (pick - 1) % teams + 1);
    }

    int number(int round, int place) {
        return (round - 1) * teams + place;
    }

    boolean holds(int pick) {
        return pick >= 1 && (rounds == 0 || pick <= teams * rounds);
    }

    /** Returns how many players will go before this pick is made. */
    int openBefore(int pick) {
        return (int) IntStream.range(1, pick).filter(each -> !used.contains(each)).count();
    }

    /** Returns the pick that takes the nth player still to go. */
    int pickOf(int nth) {
        return IntStream.iterate(1, pick -> pick + 1).filter(pick -> !used.contains(pick))
                .skip(nth - 1L).findFirst().orElseThrow();
    }
}
