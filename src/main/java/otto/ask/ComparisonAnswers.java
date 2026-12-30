package otto.ask;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import otto.advice.AnswerDelivery;
import otto.advice.ToolAnswer;
import otto.check.WeekFacts;
import otto.format.TelegramHtml;
import otto.injuries.QuestionableStarters;
import otto.lineup.ProjectionTable;
import otto.matchup.Position;
import otto.records.RunKind;
import otto.sleeper.SleeperAdapter;

/** Answers "X or Y": code writes the call and {@link StartSitReasons} explains it. */
@Component
class ComparisonAnswers {

    private static final Logger log = LoggerFactory.getLogger(ComparisonAnswers.class);

    private final UserWeekLoader loader;
    private final PlayerAnalysis players;
    private final StartSitReasons reasons;
    private final QuestionableStarters questionable;

    ComparisonAnswers(UserWeekLoader loader, PlayerAnalysis players, StartSitReasons reasons,
            QuestionableStarters questionable) {
        this.loader = loader;
        this.players = players;
        this.reasons = reasons;
        this.questionable = questionable;
    }

    /**
     * Compares two players, with the answer the user reads in its message. The
     * message holds the call alone when no reason passes its checks.
     *
     * <p>Side effects: when two projections decide the call, one or two model
     * calls and one Decision Record of kind {@link RunKind#PLAYER_COMPARISON}.
     */
    ToolAnswer<PlayerAnalysis.Comparison> compare(String first, String second, Instant now,
            AnswerDelivery delivery) {
        return ToolAnswer.from(loader.league(), league -> ToolAnswer.from(loader.week(), week -> {
            ToolAnswer<PlayerAnalysis.Comparison> answer =
                    players.compare(week, now, first, second);
            return answer.facts() == null ? answer
                    : ToolAnswer.of(written(answer.facts(), league, week, now, delivery));
        }));
    }

    private PlayerAnalysis.Comparison written(PlayerAnalysis.Comparison comparison,
            SleeperAdapter.League league, WeekFacts week, Instant now, AnswerDelivery delivery) {
        Map<String, String> why = comparison.edge() == null ? Map.of()
                : reasons.explain(List.of(call(comparison)), RunKind.PLAYER_COMPARISON, league,
                        week.weekNumber(), now, delivery);
        String table = comparison.players().stream()
                .map(ComparisonAnswers::row)
                .collect(Collectors.joining("\n", "----- COMPARISON -----\n", ""));
        return comparison.withMessage(Stream.of(Stream.of(table, comparison.call()),
                        why.values().stream(), doubt(comparison, week).stream())
                .flatMap(part -> part)
                .collect(Collectors.joining("\n\n")));
    }

    private Optional<String> doubt(PlayerAnalysis.Comparison comparison, WeekFacts week) {
        if (comparison.edge() == null) {
            return Optional.empty();
        }
        StartSitReasons.Call call = call(comparison);
        try {
            return questionable.pickedOver(call.start().playerId(), call.sit().playerId(), week);
        } catch (RuntimeException e) {
            log.error("Cannot read how likely the Questionable pick is to play; sending the "
                    + "comparison without it", e);
            return Optional.empty();
        }
    }

    private static StartSitReasons.Call call(PlayerAnalysis.Comparison comparison) {
        PlayerAnalysis.PlayerCard first = comparison.players().getFirst();
        PlayerAnalysis.PlayerCard second = comparison.players().getLast();
        return first.player().equals(comparison.pick())
                ? new StartSitReasons.Call(player(first), player(second), comparison.edge())
                : new StartSitReasons.Call(player(second), player(first), comparison.edge());
    }

    private static StartSitReasons.Player player(PlayerAnalysis.PlayerCard card) {
        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("injuryDesignation", card.status());
        notes.put("depthChart", card.role());
        if (card.production() != null) {
            notes.put("production", card.production());
        }
        if (Position.of(card.position()).isEmpty() && card.matchup().note() != null) {
            notes.put("matchup", card.matchup().note());
        }
        for (PlayerAnalysis.NewsItem item : card.news()) {
            notes.put("news" + (notes.size() + 1), Stream.of(item.headline(), item.detail(),
                            item.analysis(), item.age())
                    .filter(text -> text != null && !text.isBlank())
                    .collect(Collectors.joining(" | ")));
        }
        return new StartSitReasons.Player(card.playerId(), card.player(), card.position(),
                card.team(), Optional.of(card.projection())
                        .filter(points -> !points.equals(ProjectionTable.NO_PROJECTION)), notes);
    }

    private static String row(PlayerAnalysis.PlayerCard card) {
        return "%s: %s %s".formatted(TelegramHtml.escape(card.player()),
                card.projection().equals(ProjectionTable.NO_PROJECTION) ? "no projection"
                        : TelegramHtml.bold(card.projection()),
                LineupMessage.status(card.availability())).strip();
    }
}
