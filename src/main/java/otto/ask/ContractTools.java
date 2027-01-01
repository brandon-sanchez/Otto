package otto.ask;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import otto.advice.ToolAnswer;
import otto.dynasty.ContractLength;

/** The chat tools for NFL contracts. */
@Component
public class ContractTools {

    private final ContractLength length;

    ContractTools(ContractLength length) {
        this.length = length;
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
}
