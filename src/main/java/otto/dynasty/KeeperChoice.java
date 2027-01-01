package otto.dynasty;

import java.time.Clock;
import java.util.Optional;

import org.springframework.stereotype.Component;

import otto.directory.DirectoryPlayer;
import otto.league.LeagueWeek;
import otto.market.KeeperCost;
import otto.market.MarketPlayer;
import otto.market.MarketQuote;
import otto.market.MarketValuation;
import otto.sleeper.SourceResult;

/** Tells the user which of two players to keep for next season. */
@Component
public class KeeperChoice {

    private final ContractOutlooks outlooks;
    private final EndingDeals endingDeals;
    private final MarketValuation valuation;
    private final Clock clock;

    KeeperChoice(ContractOutlooks outlooks, EndingDeals endingDeals, MarketValuation valuation,
            Clock clock) {
        this.outlooks = outlooks;
        this.endingDeals = endingDeals;
        this.valuation = valuation;
        this.clock = clock;
    }

    /**
     * One of the two players.
     *
     * @param value his long-term trade value
     * @param afterCost that value less the pick or dollars keeping him costs
     * @param keepable false when the league's rules don't let him be kept again
     * @param star true when he is one of the best at his position this season
     * @param monthTrend how much of his value he lost or gained in a month,
     *        such as -0.45
     */
    record Option(ContractOutlook outlook, int value, int afterCost, boolean keepable,
            boolean star, Optional<Double> monthTrend) {

        /** Returns true when a new team could cost him his role; a star finds one anywhere. */
        boolean mightLeave() {
            return outlook.freeAgentNext() && !star && outlook.news().tag().isEmpty();
        }

        Option inFull() {
            return new Option(outlook.inFull(), value, afterCost, keepable, star, monthTrend);
        }

        Option withoutCost() {
            return new Option(outlook, value, value, true, star, monthTrend);
        }
    }

    /**
     * Picks between two players: first whoever the league still lets the
     * user keep, then whoever is likely to play next season unless the other
     * is worth twice as much, then whoever is worth more after what keeping
     * him costs. When they are worth about the same, the safer contract wins.
     *
     * <p>Side effects: one Sleeper news request and up to one research
     * cache write for each player, and at most one request a day to each
     * source of trade values.
     *
     * @return the answer, or unavailable in a redraft league, without
     *         contracts, or when a player has no trade value
     */
    public SourceResult<DynastyNote> between(DirectoryPlayer first, DirectoryPlayer second,
            LeagueWeek league) {
        if (!league.league().rules().longTerm()) {
            return new SourceResult.Unavailable<>("league",
                    "nobody keeps players for next season in this league");
        }
        return options(first, second, league)
                .flatMap(pair -> new SourceResult.Ok<>(KeeperWording.answer(
                        KeeperCall.between(pair.first(), pair.second()))));
    }

    /** Picks between two players as {@link #between} does, with keeping either one free. */
    SourceResult<KeeperCall> inATrade(DirectoryPlayer first, DirectoryPlayer second,
            LeagueWeek league) {
        return options(first, second, league)
                .flatMap(pair -> new SourceResult.Ok<>(KeeperCall.between(
                        pair.first().withoutCost(), pair.second().withoutCost())));
    }

    private record Options(Option first, Option second) {
    }

    private SourceResult<Options> options(DirectoryPlayer first, DirectoryPlayer second,
            LeagueWeek league) {
        return option(first, league).flatMap(one -> option(second, league)
                .flatMap(two -> new SourceResult.Ok<>(
                        one.outlook().sharesSurnameWith(two.outlook())
                                ? new Options(one.inFull(), two.inFull())
                                : new Options(one, two))));
    }

    private SourceResult<Option> option(DirectoryPlayer player, LeagueWeek league) {
        Optional<ContractOutlook> outlook = outlooks.read(player);
        if (outlook.isEmpty()) {
            return new SourceResult.Unavailable<>("contracts", "I don't have player contracts yet");
        }
        return valuation.quote(league.league(), league.rosters(),
                        new MarketValuation.Subject.Player(player.playerId(), player.fullName()),
                        clock.instant())
                .flatMap(quote -> quote.keeper().isPresent()
                        && quote.keeper().get().dynastyValue().isEmpty()
                        ? new SourceResult.Unavailable<>("market",
                                "nobody lists a long-term trade value for " + player.fullName())
                        : new SourceResult.Ok<>(option(outlook.get(), quote,
                                endingDeals.form(player, league).filter(SeasonForm::star)
                                        .isPresent())));
    }

    private static Option option(ContractOutlook outlook, MarketQuote quote, boolean star) {
        int value = quote.keeper().map(keeper -> keeper.dynastyValue().orElseThrow())
                .orElse(quote.value());
        Optional<KeeperCost> cost = quote.keeper().flatMap(MarketQuote.Keeper::cost);
        return new Option(outlook, value, value
                - cost.filter(each -> !each.spotOnly()).map(KeeperCost::value).orElse(0),
                cost.map(KeeperCost::keepable).orElse(true), star,
                quote.listing().flatMap(KeeperChoice::trend));
    }

    private static Optional<Double> trend(MarketPlayer listed) {
        return listed.trend30Day().filter(change -> listed.value() - change > 0)
                .map(change -> (double) change / (listed.value() - change));
    }
}
