package otto.ask;

import java.util.Locale;
import java.util.Optional;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import otto.advice.ToolAnswer;
import otto.draft.DraftAdvice;
import otto.draft.DraftNote;
import otto.draft.PickQuestion;
import otto.draft.RisingRookies;
import otto.lineup.PlayerPositions;

/** The chat tools for the user's drafts and this season's rookies. */
@Component
public class DraftTools {

    private final UserWeekLoader loader;
    private final DraftAdvice advice;
    private final RisingRookies rookies;

    DraftTools(UserWeekLoader loader, DraftAdvice advice, RisingRookies rookies) {
        this.loader = loader;
        this.advice = advice;
        this.rookies = rookies;
    }

    /** @param message the whole answer as Telegram HTML */
    public record Answer(String message) {
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "advise_draft_pick", description = """
            Who the user should take with one pick in his league's own draft,
            weighing the best player left against what his team needs, who
            has been picked and where players usually go. Already written:
            send its message word for word. Call this for "I have the 1.01,
            who should I take?", "should I just take a running back at
            1.05?", "what if I trade back to 1.08?", "what about 3.05?",
            "who should I draft?" and "what should I do with my first
            rounder?", and for "why?" after such an answer. For what a pick
            or player is worth, use get_market_value. To judge an offer that
            includes picks, use evaluate_trade.""")
    public ToolAnswer<Answer> adviseDraftPick(
            @ToolParam(required = false, description = """
                    The pick in the user's own words, because "3rd pick" is the
                    third of the whole draft and "my 3rd" is his pick in round 3.
                    Other examples are "1.05", "pick 29", "early 1st" and "2027
                    1st", with the year whenever he names one. Leave it out for
                    his next pick. For "why?", the pick the answer was about.""")
            String pick,
            @ToolParam(required = false, description = """
                    QB, RB, WR or TE, only when the user asks about taking that
                    position. For "why?", the one he asked about before.""")
            String position,
            @ToolParam(required = false, description = """
                    true when the user asks who to take after trading back, or
                    up, to this pick.""")
            Boolean tradedBack,
            @ToolParam(required = false, description = """
                    true when the user asks why, after an answer about this
                    pick.""")
            Boolean why, ToolContext context) {
        PickQuestion question = new PickQuestion(
                Optional.ofNullable(pick).filter(each -> !each.isBlank()),
                Optional.ofNullable(position).map(each -> each.strip().toUpperCase(Locale.ROOT))
                        .filter(PlayerPositions.SKILL::contains),
                Boolean.TRUE.equals(tradedBack));
        return CheckedAnswers.of(context).offer(ToolAnswer.from(loader.leagueWeek(),
                league -> ToolAnswer.from(advice.about(question, league),
                        note -> ToolAnswer.of(answer(note, Boolean.TRUE.equals(why))))),
                Answer::message);
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "find_rising_rookies", description = """
            One of this season's rookies who is getting the ball more and
            plays where the user is short, on another team or on nobody's.
            Already written: send its message word for word. Call this for
            "any rookies I should trade for?", "which rookies are breaking
            out?" and "any young players I should go get?", and for "why?"
            after such an answer. For veterans to buy or sell, use
            find_buy_low_sell_high. For who to draft, use
            advise_draft_pick.""")
    public ToolAnswer<Answer> findRisingRookies(
            @ToolParam(required = false, description = """
                    true when the user asks why, after an answer from this
                    tool.""")
            Boolean why, ToolContext context) {
        return CheckedAnswers.of(context).offer(ToolAnswer.from(loader.leagueWeek(),
                league -> ToolAnswer.from(rookies.best(league),
                        note -> ToolAnswer.of(answer(note, Boolean.TRUE.equals(why))))),
                Answer::message);
    }

    private static Answer answer(DraftNote note, boolean why) {
        return new Answer(why ? note.why() : note.message());
    }
}
