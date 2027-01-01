package otto.dynasty;

import java.util.Optional;

import org.springframework.stereotype.Component;

import otto.directory.DirectoryPlayer;
import otto.league.LeagueWeek;
import otto.sleeper.SourceResult;
import otto.trade.TradeWindows;

import static otto.advice.CodeWritten.headline;
import static otto.advice.CodeWritten.paragraphs;

/**
 * Judges a trade of one player for another by where they stand next season:
 * it breaks the tie in an even trade, and decides one made after the season.
 */
@Component
public class ContractSwap {

    private final ContractOutlooks outlooks;
    private final EndingDeals endingDeals;
    private final KeeperChoice keeperChoice;
    private final TradeWindows tradeWindows;

    ContractSwap(ContractOutlooks outlooks, EndingDeals endingDeals,
            KeeperChoice keeperChoice, TradeWindows tradeWindows) {
        this.outlooks = outlooks;
        this.endingDeals = endingDeals;
        this.keeperChoice = keeperChoice;
        this.tradeWindows = tradeWindows;
    }

    /**
     * @param headline what to do, as the answer's first line of Telegram HTML
     * @param reason why, as Telegram HTML
     */
    public record Verdict(String headline, String reason) {
    }

    /**
     * Decides a trade whose two sides are worth about the same.
     *
     * <p>Side effects: one Sleeper news request for each player, and a
     * research cache write for each feed that held something new.
     *
     * @return the verdict as Telegram HTML, or empty in a redraft league
     *         and when their contracts don't favor one of them
     */
    public Optional<Verdict> decide(DirectoryPlayer gets, DirectoryPlayer gives,
            LeagueWeek league) {
        if (!league.league().rules().longTerm()) {
            return Optional.empty();
        }
        return outlooks.read(gets).flatMap(one -> outlooks.read(gives).flatMap(two -> {
            boolean alike = one.sharesSurnameWith(two);
            ContractOutlook in = alike ? one.inFull() : one;
            ContractOutlook out = alike ? two.inFull() : two;
            if (in.settled() && risky(out, league)) {
                return Optional.of(verdict("Yeah, I'd take " + in.name(), in, out));
            }
            if (out.settled() && risky(in, league)) {
                return Optional.of(verdict("No, I'd keep " + out.name(), out, in));
            }
            return Optional.empty();
        }));
    }

    /**
     * Decides a trade once the regular season is over, by the players'
     * long-term values, the news about them and their contracts. It says so
     * when the league isn't taking trades.
     *
     * <p>Side effects: as {@link KeeperChoice#between}.
     *
     * @return the verdict as Telegram HTML, or empty in a redraft league
     *         and when a player has no trade value or no contracts are
     *         stored
     */
    public Optional<Verdict> afterSeason(DirectoryPlayer gets, DirectoryPlayer gives,
            LeagueWeek league) {
        if (!league.league().rules().longTerm() || !(keeperChoice.inATrade(gets, gives, league)
                instanceof SourceResult.Ok<KeeperCall>(KeeperCall call, _))) {
            return Optional.empty();
        }
        ContractOutlook better = call.keep().outlook();
        boolean take = better.player().equals(gets);
        String headline = headline((take ? "Yeah, I'd take " : "No, I'd keep ") + better.name());
        Verdict verdict = switch (call.reason()) {
            case NEWS -> new Verdict(headline, KeeperWording.inDoubt(call.drop().outlook()));
            case CONTRACT -> new Verdict(headline,
                    KeeperWording.saferDeal(better, call.drop().outlook()));
            case VALUE, COST, ONLY_ONE_ALLOWED, NEITHER_ALLOWED -> new Verdict(headline,
                    KeeperWording.worthMore(call));
            case EITHER -> new Verdict("<b>It's an even trade.</b>",
                    "They're worth about the same for next season, so go with whoever you like "
                            + "more.");
        };
        return Optional.of(tradeWindows.read(league).closed()
                ? new Verdict(verdict.headline(), paragraphs(verdict.reason(), "Trades are "
                        + "closed in your league right now, so it has to wait until they open "
                        + "again."))
                : verdict);
    }

    private boolean risky(ContractOutlook player, LeagueWeek league) {
        return player.freeAgentNext() && player.news().tag().isEmpty()
                && endingDeals.form(player.player(), league).filter(SeasonForm::star).isEmpty();
    }

    private static Verdict verdict(String call, ContractOutlook signed, ContractOutlook leaving) {
        return new Verdict(headline(call), KeeperWording.saferDeal(signed, leaving));
    }
}
