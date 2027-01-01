package otto.odds;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import otto.sleeper.SleeperAdapter.BracketGame;

/** How a team's playoffs are going, or went, by the league's own bracket. */
public sealed interface PlayoffRun {

    /** It never got in. */
    record Missed() implements PlayoffRun {
    }

    /**
     * It has a game to play.
     *
     * @param place the place it plays for, 1 for the title; empty in a
     *        round before that
     * @param opponent empty until the opponent is known
     * @param forTheTitle false once it has lost a game
     */
    record Playing(Optional<Integer> place, Optional<String> opponent, boolean forTheTitle)
            implements PlayoffRun {
    }

    /**
     * It finished in a place its last game decided, 1 for the title.
     *
     * @param opponent who it played that game against
     */
    record Placed(int place, Optional<String> opponent) implements PlayoffRun {
    }

    /** It lost and has nothing left to play for. */
    record KnockedOut(Optional<String> by) implements PlayoffRun {
    }

    /** It lost, and the bracket doesn't say yet whether it plays again. */
    record Beaten(Optional<String> by) implements PlayoffRun {
    }

    /** The bracket can't be read, or some of its teams aren't known yet. */
    record Unknown() implements PlayoffRun {
    }

    /**
     * Reads a team's playoffs from the bracket.
     *
     * @param playoffTeams how many teams make the playoffs
     * @param manager names a team by its roster id
     */
    static PlayoffRun of(List<BracketGame> bracket, int playoffTeams, int rosterId,
            Function<Integer, Optional<String>> manager) {
        List<BracketGame> own = bracket.stream()
                .filter(game -> game.rosterIds().contains(rosterId))
                .sorted(Comparator.comparingInt(BracketGame::round))
                .toList();
        if (own.isEmpty()) {
            long known = bracket.stream().flatMap(game -> game.rosterIds().stream()).distinct()
                    .count();
            return known < playoffTeams ? new Unknown() : new Missed();
        }
        BracketGame game = own.getLast();
        Optional<String> opponent = game.rosterIds().stream()
                .filter(id -> id != rosterId).findFirst().flatMap(manager);
        boolean unbeaten = own.stream().flatMap(played -> played.winner().stream())
                .allMatch(winner -> winner == rosterId);
        if (game.winner().isEmpty()) {
            return new Playing(game.place(), opponent, unbeaten);
        }
        boolean won = game.winner().get() == rosterId;
        if (game.place().isPresent()) {
            return new Placed(won ? game.place().get() : game.place().get() + 1, opponent);
        }
        return won ? new Playing(Optional.empty(), Optional.empty(), unbeaten)
                : afterLosing(game, bracket, opponent, manager);
    }

    private static PlayoffRun afterLosing(BracketGame lost, List<BracketGame> bracket,
            Optional<String> by, Function<Integer, Optional<String>> manager) {
        List<BracketGame> later = bracket.stream()
                .filter(game -> game.round() > lost.round()).toList();
        Optional<BracketGame> next = later.stream()
                .filter(game -> game.open().stream()
                        .anyMatch(place -> place.loserOf().equals(Optional.of(lost.match()))))
                .findFirst();
        if (next.isPresent()) {
            return new Playing(next.get().place(),
                    next.get().rosterIds().stream().findFirst().flatMap(manager), false);
        }
        boolean mayPlayAgain = later.stream().flatMap(game -> game.open().stream())
                .anyMatch(place -> place.winnerOf().isEmpty() && place.loserOf().isEmpty());
        return mayPlayAgain ? new Beaten(by) : new KnockedOut(by);
    }
}
