package otto.ask;

import java.time.Instant;

import org.springframework.stereotype.Component;

import otto.advice.ToolAnswer;
import otto.directory.DirectoryPlayer;
import otto.directory.PlayerLookup;
import otto.injuries.InjuryNote;
import otto.injuries.InjuryOutlooks;

/** Answers what a player's injury means for the user, and "why?" after it. Code writes both. */
@Component
public class InjuryAnswers {

    private final PlayerLookup lookup;
    private final UserWeekLoader loader;
    private final InjuryOutlooks outlooks;

    InjuryAnswers(PlayerLookup lookup, UserWeekLoader loader, InjuryOutlooks outlooks) {
        this.lookup = lookup;
        this.loader = loader;
        this.outlooks = outlooks;
    }

    /** @param message the whole answer as Telegram HTML */
    public record Answer(String player, String message) {
    }

    /**
     * Answers one question about a hurt player.
     *
     * @param reference the player, by name or Sleeper id
     * @param why true for what the answer rests on instead of the answer
     * @return the answer, or why there is none, including when he isn't hurt
     */
    ToolAnswer<Answer> answer(String reference, boolean why, Instant now) {
        return switch (lookup.find(reference)) {
            case PlayerLookup.Match.NotFound notFound -> ToolAnswer.unavailable(notFound.reason());
            case PlayerLookup.Match.Found(DirectoryPlayer player) -> ToolAnswer.from(
                    loader.leagueWeek(), league -> outlooks.about(player, league, now)
                            .map(note -> ToolAnswer.of(new Answer(player.fullName(), why
                                    ? note.why() : note.message())))
                            .orElseGet(() -> ToolAnswer.unavailable(
                                    "%s has no injury I can judge right now"
                                            .formatted(player.fullName()))));
        };
    }
}
