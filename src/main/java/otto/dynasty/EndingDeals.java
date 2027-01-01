package otto.dynasty;

import java.util.Optional;

import org.springframework.stereotype.Component;

import otto.directory.DirectoryPlayer;
import otto.league.LeagueWeek;
import otto.nflverse.NflverseStore;
import otto.trade.TradeWindows;

/**
 * Tells the user whether to sell one of his own starters before the
 * player's contract runs out, in a league where next season counts.
 */
@Component
public class EndingDeals {

    private final ContractOutlooks outlooks;
    private final Quarterback.Finder quarterbacks;
    private final NflverseStore nflverse;
    private final TradeWindows tradeWindows;

    EndingDeals(ContractOutlooks outlooks, Quarterback.Finder quarterbacks,
            NflverseStore nflverse, TradeWindows tradeWindows) {
        this.outlooks = outlooks;
        this.quarterbacks = quarterbacks;
        this.nflverse = nflverse;
        this.tradeWindows = tradeWindows;
    }

    /**
     * Returns the advice, or empty when his contract is no reason to sell
     * or keep him: it doesn't end this season, his team can keep him
     * anyway, he isn't a fantasy starter on the user's team, the news says he
     * has a new deal or might not play next season, or the league is redraft.
     *
     * <p>Side effects: one or two Sleeper news requests, and a research
     * cache write for each feed that held something new.
     */
    public Optional<DynastyNote> about(DirectoryPlayer player, LeagueWeek league) {
        if (!league.league().rules().longTerm() || league.userRoster()
                .filter(user -> user.holds(player.playerId())).isEmpty()) {
            return Optional.empty();
        }
        Optional<SeasonForm> form = form(player, league);
        if (form.isEmpty()) {
            return Optional.empty();
        }
        return outlooks.read(player)
                .filter(outlook -> outlook.freeAgentNext() && !outlook.news().inDoubt())
                .map(outlook -> form.get().star() || outlook.news().tag().isPresent()
                        ? EndingDealWording.keep(outlook, form.get(), quarterback(player))
                        : EndingDealWording.shop(outlook, form.get(),
                                tradeWindows.read(league).closed()));
    }

    /** Returns his season in the league's scoring, or empty when he isn't a fantasy starter. */
    Optional<SeasonForm> form(DirectoryPlayer player, LeagueWeek league) {
        return nflverse.weeklyStats().filter(stats -> !stats.priorSeasonFinal())
                .flatMap(stats -> nflverse.playerIds()
                        .flatMap(ids -> ids.gsisFor(player.playerId()))
                        .flatMap(gsisId -> SeasonForm.of(stats, gsisId, league.week().scoring())));
    }

    private Optional<Quarterback> quarterback(DirectoryPlayer player) {
        return "RB".equals(player.position()) || player.team() == null ? Optional.empty()
                : quarterbacks.late(player.team());
    }
}
