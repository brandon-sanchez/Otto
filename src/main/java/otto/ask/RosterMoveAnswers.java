package otto.ask;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import otto.advice.ToolAnswer;
import otto.directory.DirectoryPlayer;
import otto.directory.PlayerLookup;
import otto.events.Event;
import otto.events.EventLog;
import otto.moves.RosterMove;
import otto.moves.RosterMoves;
import otto.moves.RosterMoves.TradeRecord;

/**
 * Answers "why?" about a roster move message Otto sent, and what an NFL
 * trade did to any player. Code writes both.
 */
@Component
public class RosterMoveAnswers {

    /** How long after a roster move message "why?" can still mean that message. */
    private static final Duration ASKED_ABOUT = Duration.ofHours(24);

    private final PlayerLookup lookup;
    private final RosterMoves moves;
    private final UserWeekLoader loader;
    private final EventLog eventLog;

    RosterMoveAnswers(PlayerLookup lookup, RosterMoves moves, UserWeekLoader loader,
            EventLog eventLog) {
        this.lookup = lookup;
        this.moves = moves;
        this.loader = loader;
        this.eventLog = eventLog;
    }

    /** @param message the whole answer as Telegram HTML */
    public record Answer(String player, String message) {
    }

    /**
     * Answers one question about a player's NFL trade or injury.
     *
     * @param reference the player, by name or Sleeper id
     * @param why true to explain the last message Otto sent about him;
     *        with no such message, the stats behind his trade are given instead
     * @return the answer, or why there is none
     */
    ToolAnswer<Answer> answer(String reference, boolean why, Instant now) {
        return switch (lookup.find(reference)) {
            case PlayerLookup.Match.NotFound notFound -> ToolAnswer.unavailable(notFound.reason());
            case PlayerLookup.Match.Found(DirectoryPlayer player) -> {
                Optional<String> sent = why ? last(sent(now).filter(event -> player.playerId()
                                .equals(event.facts().get("playerId"))))
                        .map(event -> event.facts().get(RosterMove.WHY_FACT)) : Optional.empty();
                yield sent.map(message -> answered(player, message))
                        .orElseGet(() -> trade(player, why));
            }
        };
    }

    private ToolAnswer<Answer> trade(DirectoryPlayer player, boolean why) {
        return ToolAnswer.from(loader.week(), week -> switch (moves.tradeOf(player, week)) {
            case TradeRecord.Traded(String message, String behind) ->
                    answered(player, why ? behind : message);
            case TradeRecord.NotTraded _ -> ToolAnswer.unavailable(
                    "I have no NFL trade on record for %s this season"
                            .formatted(player.fullName()));
            case TradeRecord.Unknown _ -> ToolAnswer.unavailable(
                    ("I can't check this season's NFL trades for %s right now, so he may have "
                            + "been traded").formatted(player.fullName()));
        });
    }

    private static ToolAnswer<Answer> answered(DirectoryPlayer player, String message) {
        return ToolAnswer.of(new Answer(player.fullName(), message));
    }

    /**
     * Returns the roster move messages sent in the last day, oldest first,
     * so a chat model can tell what "why?" is about.
     */
    List<Message> recent(Instant now) {
        return sent(now)
                .map(event -> new Message(event.at(), event.facts().get("text")))
                .sorted(Comparator.comparing(Message::at))
                .toList();
    }

    record Message(Instant at, String text) {
    }

    private Stream<Event> sent(Instant now) {
        Instant oldest = now.minus(ASKED_ABOUT);
        return eventLog.all().stream()
                .filter(event -> event.facts().containsKey(RosterMove.WHY_FACT))
                .filter(event -> event.at().isAfter(oldest));
    }

    private static Optional<Event> last(Stream<Event> events) {
        return events.max(Comparator.comparing(Event::at));
    }
}
