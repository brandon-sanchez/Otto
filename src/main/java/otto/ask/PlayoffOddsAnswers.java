package otto.ask;

import java.time.Instant;

import org.springframework.stereotype.Component;

import otto.advice.ToolAnswer;
import otto.ask.PlayoffOddsWording.NextYear;
import otto.league.LeagueWeek;
import otto.odds.Outlook;
import otto.odds.PlayoffOdds;
import otto.snapshot.RosterSnapshot;
import otto.trade.TradeWindow;
import otto.trade.TradeWindows;

/** Answers whether the user makes the playoffs, and "why?" after it. Code writes both. */
@Component
public class PlayoffOddsAnswers {

    private final UserWeekLoader loader;
    private final PlayoffOdds odds;
    private final TradeWindows windows;
    private final VeteranToSell veterans;

    PlayoffOddsAnswers(UserWeekLoader loader, PlayoffOdds odds, TradeWindows windows,
            VeteranToSell veterans) {
        this.loader = loader;
        this.odds = odds;
        this.windows = windows;
        this.veterans = veterans;
    }

    /** @param message the whole answer as Telegram HTML */
    public record Answer(String message) {
    }

    /** @param why true for what the answer rests on instead of the answer */
    ToolAnswer<Answer> answer(boolean why, Instant now) {
        return ToolAnswer.from(loader.leagueWeek(), league -> league.userRoster()
                .map(user -> {
                    Outlook outlook = odds.outlook(league, user, now);
                    return ToolAnswer.of(new Answer(why ? PlayoffOddsWording.why(outlook)
                            : PlayoffOddsWording.write(outlook, league.league().rules().longTerm(),
                                    () -> nextYear(league, user, now))));
                })
                .orElseGet(() -> ToolAnswer.unavailable("no team in this league is the user's")));
    }

    private NextYear nextYear(LeagueWeek league, RosterSnapshot user, Instant now) {
        TradeWindow window = windows.read(league);
        if (window.closed()) {
            return new NextYear.TradesClosed();
        }
        NextYear.Deadline deadline = window instanceof TradeWindow.FinalWeek
                ? NextYear.Deadline.THIS_WEEK
                : league.league().tradeDeadline().isPresent() ? NextYear.Deadline.AHEAD
                : NextYear.Deadline.NONE;
        return new NextYear.Sell(veterans.find(league, user, now), deadline);
    }
}
