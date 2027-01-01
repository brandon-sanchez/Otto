package otto.draft;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import otto.league.LeagueWeek;
import otto.market.MarketFormat;
import otto.sleeper.LeagueRules;
import otto.sleeper.SleeperDrafts;
import otto.sleeper.SourceResult;
import otto.sleeper.UpcomingDraft;
import otto.snapshot.RosterSnapshot;

/** Tells the user who to take with a pick in his league's next draft. */
@Component
public class DraftAdvice {

    private final SleeperDrafts drafts;
    private final RookieDraft rookieDraft;
    private final RegularDraft regularDraft;

    DraftAdvice(SleeperDrafts drafts, RookieDraft rookieDraft, RegularDraft regularDraft) {
        this.drafts = drafts;
        this.rookieDraft = rookieDraft;
        this.regularDraft = regularDraft;
    }

    /**
     * Answers one question about a pick.
     *
     * <p>Side effects: up to five Sleeper requests for the draft as it stands
     * now, and at most one request a day to each source of values and draft
     * positions.
     *
     * @return the answer, or unavailable with the reason in plain words when
     *         his team or the pick he named can't be told
     */
    public SourceResult<DraftNote> about(PickQuestion question, LeagueWeek league) {
        Optional<RosterSnapshot> user = league.userRoster();
        if (user.isEmpty()) {
            return new SourceResult.Unavailable<>("league", "no team in this league is yours");
        }
        if (MarketFormat.neededBy(league.league()).isEmpty()) {
            return new SourceResult.Unavailable<>("league", "the league's settings don't say its "
                    + "format or how many teams it has, and trade values depend on both");
        }
        return switch (drafts.upcoming(league.league().leagueId())) {
            case SourceResult.Unavailable<Optional<UpcomingDraft>> _ -> new SourceResult.Ok<>(
                    DraftReplies.draftOutOfReach());
            case SourceResult.Ok<Optional<UpcomingDraft>>(
                    Optional<UpcomingDraft> draft, _) -> {
                if (draft.filter(each -> each.order() == UpcomingDraft.Order.AUCTION)
                        .isPresent()) {
                    yield new SourceResult.Ok<>(DraftReplies.auction());
                }
                if (takesRookies(league, draft)) {
                    yield rookieDraft.answer(question, league, user.get(), draft);
                }
                yield draft.isEmpty() ? new SourceResult.Ok<>(DraftReplies.noDraft())
                        : regularDraft.answer(question, league, user.get(), draft.get());
            }
        };
    }

    private static boolean takesRookies(LeagueWeek league, Optional<UpcomingDraft> draft) {
        if (draft.filter(UpcomingDraft::rookiesOnly).isPresent()) {
            return true;
        }
        return league.league().rules().format()
                .filter(format -> format == LeagueRules.LeagueFormat.DYNASTY).isPresent()
                && !firstDraft(league, draft);
    }

    private static boolean firstDraft(LeagueWeek league, Optional<UpcomingDraft> draft) {
        Set<String> made = draft.map(UpcomingDraft::taken).orElse(Set.of());
        return league.rosters().stream().flatMap(roster -> roster.players().stream())
                .allMatch(made::contains);
    }
}
