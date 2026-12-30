package otto.draft;

import java.time.Clock;
import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import otto.check.SeasonWeek;
import otto.directory.DirectoryPlayer;
import otto.directory.PlayerDirectory;
import otto.directory.PlayerDirectoryStore;
import otto.league.LeagueWeek;
import otto.market.DraftPick;
import otto.market.MarketFormat;
import otto.market.MarketValuation;
import otto.sleeper.SourceResult;
import otto.sleeper.UpcomingDraft;
import otto.snapshot.RosterSnapshot;
import otto.trade.LeaguePicks;

/** Answers questions about a dynasty league's rookie draft. */
@Component
class RookieDraft {

    private static final Month CLASS_LISTED_BY = Month.FEBRUARY;

    private final RookieClass rookies;
    private final LeaguePicks leaguePicks;
    private final PlayerDirectoryStore directory;
    private final MarketValuation valuation;
    private final Clock clock;

    RookieDraft(RookieClass rookies, LeaguePicks leaguePicks, PlayerDirectoryStore directory,
            MarketValuation valuation, Clock clock) {
        this.rookies = rookies;
        this.leaguePicks = leaguePicks;
        this.directory = directory;
        this.valuation = valuation;
        this.clock = clock;
    }

    /**
     * Answers a question about a pick in the rookie draft.
     *
     * @param draft the league's draft, empty until the league makes one
     * @return the answer, or unavailable when the words name no pick
     */
    SourceResult<DraftNote> answer(PickQuestion question, LeagueWeek league,
            RosterSnapshot user, Optional<UpcomingDraft> draft) {
        int year = draft.map(each -> Integer.parseInt(each.season()))
                .orElseGet(() -> nextRookieDraft(league));
        Optional<DraftNote> anotherYear = question.aboutAnotherYear(year,
                season(league).orElseGet(() -> today().getYear()) + 1);
        if (anotherYear.isPresent()) {
            return new SourceResult.Ok<>(anotherYear.get());
        }
        PickGrid grid = PickGrid.of(draft, league.league().rules());
        Set<String> taken = draft.map(UpcomingDraft::taken).orElse(Set.of());
        if (!(rookies.read(league,
                MarketFormat.neededBy(league.league()).getLast(), year, taken, clock.instant())
                instanceof SourceResult.Ok<Optional<PlayerPool>>(
                        Optional<PlayerPool> priced, _))
                || !(valuation.rostered(league.league(), league.rosters(), clock.instant())
                        instanceof SourceResult.Ok<MarketValuation.LeagueValues>(
                                MarketValuation.LeagueValues values, _))) {
            return new SourceResult.Ok<>(DraftReplies.noValues());
        }
        Set<String> drafted = positionsDrafted(draft, user.rosterId());
        List<Need> needs = question.needs(new RosterNeeds(league, values, user).needs().stream()
                .filter(need -> !drafted.contains(need.position())).toList());
        LeaguePicks.Held held = draft.filter(UpcomingDraft::orderSet)
                .map(ordered -> stillToMake(ordered, user.rosterId(), year))
                .orElseGet(() -> leaguePicks.heldIn(league, user, year, grid.rounds() == 0
                        ? LeaguePicks.FALLBACK_ROUNDS : grid.rounds()));
        if (priced.isEmpty()) {
            return new SourceResult.Ok<>(DraftReplies.tooEarly(year, needs, held,
                    today().isBefore(LocalDate.of(year, CLASS_LISTED_BY, 1))));
        }
        PlayerPool pool = priced.get();
        return new PickFinder(grid, draft, user.rosterId(), held).answer(question.pick(),
                (spot, next) -> new PickAnswer(question, spot, grid, pool, needs, next,
                        "you don't have a position you have to fill").write());
    }

    private static LeaguePicks.Held stillToMake(UpcomingDraft draft, int rosterId, int year) {
        return new LeaguePicks.Held(draft.openPicksOf(rosterId).stream()
                .map(pick -> new DraftPick(year, (pick - 1) / draft.teams() + 1,
                        Optional.empty())).toList(), true);
    }

    private Set<String> positionsDrafted(Optional<UpcomingDraft> draft, int rosterId) {
        Map<String, DirectoryPlayer> players = directory.read().map(PlayerDirectory::players)
                .orElse(Map.of());
        return draft.stream().flatMap(each -> each.made().stream())
                .filter(pick -> pick.rosterId() == rosterId)
                .map(pick -> players.get(pick.playerId())).filter(Objects::nonNull)
                .map(DirectoryPlayer::position).collect(Collectors.toSet());
    }

    private int nextRookieDraft(LeagueWeek league) {
        return season(league).map(season -> season + 1).orElseGet(() -> today().getYear());
    }

    private static Optional<Integer> season(LeagueWeek league) {
        return league.week().seasonWeek().map(SeasonWeek::season)
                .filter(season -> season.matches("\\d{4}")).map(Integer::parseInt);
    }

    private LocalDate today() {
        return clock.instant().atZone(ZoneOffset.UTC).toLocalDate();
    }
}
