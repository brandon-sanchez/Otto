package otto.ask;

import java.util.function.Function;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import otto.advice.ToolAnswer;
import otto.directory.DirectoryPlayer;
import otto.directory.PlayerLookup;
import otto.dynasty.ContractLength;
import otto.dynasty.KeeperChoice;

/** The chat tools for who a player is signed with and who to keep for next season. */
@Component
public class ContractTools {

    private final ContractLength length;
    private final KeeperChoice keeperChoice;
    private final PlayerLookup lookup;
    private final UserWeekLoader loader;

    ContractTools(ContractLength length, KeeperChoice keeperChoice, PlayerLookup lookup,
            UserWeekLoader loader) {
        this.length = length;
        this.keeperChoice = keeperChoice;
        this.lookup = lookup;
        this.loader = loader;
    }

    /** @param message the whole answer as Telegram HTML */
    public record Answer(String message) {
    }

    @LeagueNeed(LeagueNeed.When.NEVER)
    @Tool(name = "get_contract", description = """
            How long an NFL player is signed for and when he becomes a free
            agent. Already written: send it word for word. Call this for
            "how long is X signed for?", "when is X a free agent?" and "is
            X's contract up?". To ask whether to sell a player whose deal is
            ending, use find_buy_low_sell_high.""")
    public ToolAnswer<Answer> getContract(
            @ToolParam(description = "The player, by name or Sleeper player id")
            String player, ToolContext context) {
        return CheckedAnswers.of(context).offer(ToolAnswer.from(length.of(player),
                message -> ToolAnswer.of(new Answer(message))), Answer::message);
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "choose_keeper", description = """
            Which of two players to keep for next season in a keeper or
            dynasty league, from the news about them, what they are worth
            after what keeping them costs, and their NFL contracts. Already
            written: send its message word for word. Call this for "I can
            only keep one, X or Y?" and "who should I keep, X or Y?", and
            for "why?" after such an answer. For who to start this week, use
            compare_players.""")
    public ToolAnswer<Answer> chooseKeeper(
            @ToolParam(description = "One player, by name or Sleeper player id")
            String first,
            @ToolParam(description = "The other player, by name or Sleeper player id")
            String second,
            @ToolParam(required = false, description = """
                    true when the user asks why, after an answer about these two
                    players.""")
            Boolean why, ToolContext context) {
        return CheckedAnswers.of(context).offer(found(first, one -> found(second,
                two -> ToolAnswer.from(loader.leagueWeek(), league -> ToolAnswer.from(
                        keeperChoice.between(one, two, league), note -> ToolAnswer.of(new Answer(
                                Boolean.TRUE.equals(why) ? note.why() : note.message())))))),
                Answer::message);
    }

    private ToolAnswer<Answer> found(String reference,
            Function<DirectoryPlayer, ToolAnswer<Answer>> answer) {
        return switch (lookup.find(reference)) {
            case PlayerLookup.Match.NotFound notFound -> ToolAnswer.unavailable(notFound.reason());
            case PlayerLookup.Match.Found(DirectoryPlayer player) -> answer.apply(player);
        };
    }
}
