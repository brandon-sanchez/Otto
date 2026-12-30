package otto.trade;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import org.springframework.stereotype.Component;

import otto.OttoProperties;
import otto.check.SeasonWeek;
import otto.league.LeagueWeek;
import otto.market.DraftPick;
import otto.market.MarketQuote;
import otto.market.MarketValuation;
import otto.sleeper.SleeperAdapter;
import otto.sleeper.SourceResult;
import otto.snapshot.RosterSnapshot;

/**
 * The future rookie picks every team in a league holds, from Sleeper's
 * {@code traded_picks} list, priced at market value in the league's
 * format.
 */
@Component
public class LeaguePicks {

    /**
     * The rounds a held pick is counted from when the league doesn't say
     * how many its rookie drafts run. Every rookie draft runs at least
     * two, so a pick in them always exists; a later round may not.
     */
    public static final int FALLBACK_ROUNDS = 2;

    /** The drafts a held pick is counted from: the next three. */
    public static final int DRAFTS = 3;

    private final SleeperAdapter sleeper;
    private final MarketValuation valuation;

    LeaguePicks(SleeperAdapter sleeper, MarketValuation valuation, OttoProperties properties) {
        this.sleeper = sleeper.cachedWithin(properties.sleeperCadence());
        this.valuation = valuation;
    }

    /**
     * One pick a team holds and what the market pays for it.
     *
     * @param pick the pick, placed early, mid or late in its round when
     *        the standings say where
     */
    public record PricedPick(DraftPick pick, int value) {

        /** Returns the pick as a trade names it, such as "2027 early 1st-round pick". */
        public String reference() {
            return pick.describe();
        }
    }

    /**
     * Prices every pick each team holds in every round of the next
     * {@link #DRAFTS} rookie drafts, as many rounds as the league's
     * {@code draft_rounds} says, or {@link #FALLBACK_ROUNDS} when it
     * doesn't. A pick the market does not price is left out.
     *
     * <p>Side effects: Sleeper's traded picks through the cadence-gated
     * adapter, and the market value reads.
     *
     * @return each team's priced picks by roster id; empty in a redraft
     *         league, where the market prices no pick
     */
    public Map<Integer, List<PricedPick>> priced(LeagueWeek league, Instant now) {
        HeldPicks held = held(league, new ArrayList<>());
        int rounds = league.league().rules().draftRounds().orElse(FALLBACK_ROUNDS);
        Map<Integer, List<PricedPick>> byTeam = new LinkedHashMap<>();
        for (RosterSnapshot team : league.rosters()) {
            List<PricedPick> picks = held.heldBy(team, rounds, DRAFTS).stream()
                    .flatMap(pick -> value(league, pick, now)
                            .map(value -> new PricedPick(pick, value)).stream())
                    .toList();
            if (!picks.isEmpty()) {
                byTeam.put(team.rosterId(), picks);
            }
        }
        return byTeam;
    }

    /**
     * The picks one team holds in one rookie draft.
     *
     * @param picks round by round, each placed early, mid or late in its
     *        round when this season's standings say where
     * @param tradesKnown false when Sleeper could not say which picks have
     *        moved, so the team is assumed to hold its own
     */
    public record Held(List<DraftPick> picks, boolean tradesKnown) {
    }

    /**
     * Returns the picks a team holds in the rookie draft of one year.
     *
     * <p>Side effects: Sleeper's traded picks through the cadence-gated
     * adapter.
     *
     * @param rounds how many rounds of the draft to look at
     */
    public Held heldIn(LeagueWeek league, RosterSnapshot team, int year, int rounds) {
        List<String> notes = new ArrayList<>();
        List<DraftPick> picks = HeldPicks.of(traded(notes), league.rosters(),
                OptionalInt.of(year)).heldBy(team, rounds, 1);
        return new Held(picks, notes.isEmpty());
    }

    /**
     * Who holds which pick, Sleeper's traded picks read once.
     *
     * @param notes receives a sentence when Sleeper could not say which
     *        picks have moved, so each team is assumed to hold its own
     */
    HeldPicks held(LeagueWeek league, List<String> notes) {
        return HeldPicks.of(traded(notes), league.rosters(), nextDraft(league));
    }

    private List<SleeperAdapter.TradedPick> traded(List<String> notes) {
        return switch (sleeper.tradedPicks()) {
            case SourceResult.Ok<List<SleeperAdapter.TradedPick>> ok -> ok.value();
            case SourceResult.Unavailable<List<SleeperAdapter.TradedPick>> _ -> {
                notes.add("I couldn't read from Sleeper which picks have changed hands, so I "
                        + "assumed each team still holds its own");
                yield List.of();
            }
        };
    }

    /**
     * The pick's market value, read without its place in the round when
     * the market has no price for the placed pick.
     */
    SourceResult<MarketQuote> quote(LeagueWeek league, DraftPick pick, Instant now) {
        SourceResult<MarketQuote> quote = valuation.quote(league.league(), league.rosters(),
                new MarketValuation.Subject.Pick(pick), now);
        if (quote instanceof SourceResult.Unavailable<MarketQuote> && pick.slot().isPresent()) {
            return valuation.quote(league.league(), league.rosters(),
                    new MarketValuation.Subject.Pick(
                            new DraftPick(pick.year(), pick.round(), Optional.empty())), now);
        }
        return quote;
    }

    /**
     * The market value of a pick issued to one team, placed in its round
     * by that team's standing. A trade that already happened names who
     * holds what, so Sleeper's traded picks are not read.
     */
    SourceResult<MarketQuote> quoteIssuedTo(LeagueWeek league, DraftPick pick,
            int originalRosterId, Instant now) {
        HeldPicks standings = HeldPicks.of(List.of(), league.rosters(), nextDraft(league));
        return quote(league, standings.issuedTo(pick, originalRosterId), now);
    }

    private Optional<Integer> value(LeagueWeek league, DraftPick pick, Instant now) {
        return switch (quote(league, pick, now)) {
            case SourceResult.Ok<MarketQuote> ok -> Optional.of(ok.value().value());
            case SourceResult.Unavailable<MarketQuote> _ -> Optional.empty();
        };
    }

    private static OptionalInt nextDraft(LeagueWeek league) {
        return league.week().seasonWeek()
                .map(SeasonWeek::season)
                .filter(season -> season.matches("\\d{4}"))
                .map(season -> OptionalInt.of(Integer.parseInt(season) + 1))
                .orElse(OptionalInt.empty());
    }
}
