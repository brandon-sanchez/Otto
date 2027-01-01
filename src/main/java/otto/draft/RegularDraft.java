package otto.draft;

import java.time.Clock;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import otto.directory.DirectoryPlayer;
import otto.directory.PlayerDirectory;
import otto.directory.PlayerDirectoryStore;
import otto.league.LeagueWeek;
import otto.lineup.PlayerPositions;
import otto.market.MarketFormat;
import otto.sleeper.SleeperAdapter;
import otto.sleeper.SleeperDrafts;
import otto.sleeper.SourceResult;
import otto.sleeper.UpcomingDraft;
import otto.snapshot.RosterSnapshot;
import otto.trade.LeaguePicks;

/**
 * Answers questions about a draft that takes everyone: a redraft or keeper
 * league's, or a dynasty league's first.
 */
@Component
class RegularDraft {

    private final OpenPool players;
    private final SleeperAdapter sleeper;
    private final LeaguePicks leaguePicks;
    private final PlayerDirectoryStore directory;
    private final Clock clock;

    RegularDraft(OpenPool players, SleeperAdapter sleeper, LeaguePicks leaguePicks,
            PlayerDirectoryStore directory, Clock clock) {
        this.players = players;
        this.sleeper = sleeper;
        this.leaguePicks = leaguePicks;
        this.directory = directory;
        this.clock = clock;
    }

    /**
     * Answers a question about a pick.
     *
     * <p>Side effects: one Sleeper request for the players teams are keeping,
     * besides those of {@link OpenPool}.
     *
     * @return the answer, or unavailable when the words name no pick
     */
    SourceResult<DraftNote> answer(PickQuestion question, LeagueWeek league,
            RosterSnapshot user, UpcomingDraft draft) {
        int year = Integer.parseInt(draft.season());
        Optional<DraftNote> anotherYear = question.aboutAnotherYear(year, year + 1);
        if (anotherYear.isPresent()) {
            return new SourceResult.Ok<>(anotherYear.get());
        }
        if (!(sleeper.keepers() instanceof SourceResult.Ok<Set<String>>(Set<String> kept, _))) {
            return new SourceResult.Ok<>(DraftReplies.draftOutOfReach());
        }
        Set<String> taken = new HashSet<>(kept);
        taken.addAll(draft.taken());
        if (!(players.read(MarketFormat.neededBy(league.league()).getFirst(), draft.season(),
                taken, taken.isEmpty(), clock.instant())
                instanceof SourceResult.Ok<PlayerPool>(PlayerPool pool, _))) {
            return new SourceResult.Ok<>(DraftReplies.noValues());
        }
        PickGrid grid = PickGrid.of(Optional.of(draft), league.league().rules());
        OpenSpots spots = openSpots(league, user, draft, kept);
        LeaguePicks.Held held = leaguePicks.heldIn(league, user, year, grid.rounds());
        String keepers = keepersToCome(league, draft, taken);
        return new PickFinder(grid, Optional.of(draft), user.rosterId(), held)
                .answer(question.pick(), (spot, next) -> advise(question, spot, next, grid, pool,
                        spots, draft.openPicksOf(user.rosterId())).adding(keepers));
    }

    private static String keepersToCome(LeagueWeek league, UpcomingDraft draft,
            Set<String> taken) {
        boolean started = !draft.made().stream().allMatch(SleeperDrafts.Pick::keeper);
        boolean someTeamKeepsNobodyYet = league.rosters().stream().map(RosterSnapshot::players)
                .anyMatch(players -> !players.isEmpty() && Collections.disjoint(players, taken));
        return league.league().rules().keeper() && !started && someTeamKeepsNobodyYet
                ? DraftReplies.keepersToCome(!taken.isEmpty()) : "";
    }

    private static DraftNote advise(PickQuestion question, PickAnswer.Spot spot,
            OptionalInt next, PickGrid grid, PlayerPool pool, OpenSpots spots,
            List<Integer> openPicks) {
        int left = (int) openPicks.stream().filter(pick -> pick >= spot.pick()).count();
        List<Prospect> board = pool.after(grid.openBefore(spot.pick()));
        Optional<DraftNote> lastSpots = question.position().isPresent()
                || !openPicks.contains(spot.pick()) ? Optional.empty()
                : lastSpots(spot, left, spots, board);
        if (lastSpots.isPresent()) {
            return lastSpots.get();
        }
        List<Need> needs = spots.mine().isEmpty() ? List.of() : spots.needs().stream()
                .sorted(Comparator.comparingInt((Need need) -> bestValueAt(need, board)).reversed())
                .toList();
        return new PickAnswer(question, spot, grid, pool, question.needs(needs), next,
                spots.mine().isEmpty() ? "it's too early to worry about what you need"
                        : "your starting spots are full").write();
    }

    private static Optional<DraftNote> lastSpots(PickAnswer.Spot spot, int left, OpenSpots spots,
            List<Prospect> board) {
        Set<String> others = spots.kickerAndDefense();
        if (!others.isEmpty() && left <= others.size()) {
            return Optional.of(DraftReplies.kickerOrDefense(others, left));
        }
        if (left > spots.spots().size()) {
            return Optional.empty();
        }
        return spots.needs().stream().max(Comparator.comparingInt(need -> bestValueAt(need, board)))
                .flatMap(need -> board.stream()
                        .filter(player -> player.position().equals(need.position())).findFirst()
                        .map(player -> DraftReplies.lastSpot(player, need, spot.named(), left,
                                spots.spots().size())));
    }

    private static int bestValueAt(Need need, List<Prospect> board) {
        return board.stream().filter(player -> player.position().equals(need.position()))
                .mapToInt(Prospect::value).findFirst().orElse(0);
    }

    private OpenSpots openSpots(LeagueWeek league, RosterSnapshot user, UpcomingDraft draft,
            Set<String> kept) {
        Map<String, DirectoryPlayer> known = directory.read().map(PlayerDirectory::players)
                .orElse(Map.of());
        List<String> mine = Stream.concat(user.players().stream().filter(kept::contains),
                draft.made().stream().filter(pick -> pick.rosterId() == user.rosterId())
                        .map(SleeperDrafts.Pick::playerId)).distinct().toList();
        return OpenSpots.of(league.week().startingSlots(),
                mine.stream().map(known::get).filter(Objects::nonNull).toList(),
                mine.stream().filter(id -> !known.containsKey(id)).map(id -> PlayerPositions
                        .defenseTeam(id).isPresent() ? PlayerPositions.DEFENSE
                        : PlayerPositions.KICKER).toList());
    }
}
