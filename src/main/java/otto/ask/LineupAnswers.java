package otto.ask;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import otto.advice.AnswerDelivery;
import otto.advice.ToolAnswer;
import otto.injuries.InjuryNote;
import otto.injuries.QuestionableStarters;
import otto.league.LeagueWeek;
import otto.league.UserWeek;
import otto.lineup.GameWeek;
import otto.records.RunKind;
import otto.sleeper.SleeperAdapter;
import otto.sleeper.SourceResult;

/**
 * Answers lineup questions for the week the user means: this week by
 * default, next week, or a week he names. A question about "this week"
 * after its last game has finished is about next week, because that is
 * the only lineup left to set.
 */
@Component
public class LineupAnswers {

    private static final Logger log = LoggerFactory.getLogger(LineupAnswers.class);

    private static final String NEXT = "next";
    private static final List<String> THIS = List.of("", "this", "current");

    private final UserWeekLoader loader;
    private final LineupPlanner planner;
    private final StartSitReasons reasons;
    private final QuestionableStarters questionable;

    LineupAnswers(UserWeekLoader loader, LineupPlanner planner, StartSitReasons reasons,
            QuestionableStarters questionable) {
        this.loader = loader;
        this.planner = planner;
        this.reasons = reasons;
        this.questionable = questionable;
    }

    /** The week a question covers, or why Otto cannot plan it. */
    private sealed interface Target {

        /**
         * @param finishedWeek the week that just ended when the user
         *        asked about it, so the answer can say why it covers the
         *        next one; null when he got the week he asked for
         */
        record Week(UserWeek team, int number, Integer finishedWeek) implements Target {
        }

        record Rejected(String reason) implements Target {
        }
    }

    /**
     * Returns the recommended lineup for the week the user asked about, with
     * the answer he reads in its message.
     *
     * <p>Side effects: when a swap needs explaining, one or two model calls and
     * one Decision Record of kind {@link RunKind#LINEUP_REASONS}.
     *
     * @param week "next", a week number, or null or blank for this week
     * @param delivery how the message reaches the user
     */
    public ToolAnswer<LineupPlanner.LineupPlan> recommend(String week, Instant now,
            AnswerDelivery delivery) {
        return switch (target(week)) {
            case Target.Rejected rejected -> ToolAnswer.unavailable(rejected.reason());
            case Target.Week target -> {
                ToolAnswer<LineupPlanner.LineupPlan> answer = planner.recommend(target.team(), now);
                yield answer.facts() == null
                        ? answer
                        : ToolAnswer.of(written(target,
                                explained(target, answer.facts(), now, delivery), now));
            }
        };
    }

    private LineupPlanner.LineupPlan written(Target.Week target,
            LineupPlanner.LineupPlan plan, Instant now) {
        return plan.withMessage(LineupMessage.write(target.team(), plan, now, target.number(),
                target.finishedWeek(), injuryNotes(target.team(), now)));
    }

    /** Returns nothing for a later week, because an injury report covers only the week in hand. */
    private List<InjuryNote> injuryNotes(UserWeek team, Instant now) {
        if (!(loader.leagueWeek() instanceof SourceResult.Ok<LeagueWeek> league)
                || !league.value().week().weekKey().equals(team.weekKey())) {
            return List.of();
        }
        try {
            return questionable.notes(league.value(), team.roster(),
                    planner.bestLineup(team, now), now);
        } catch (RuntimeException e) {
            log.error("Cannot read how likely the Questionable starters are to play; sending the "
                    + "lineup without it", e);
            return List.of();
        }
    }

    private LineupPlanner.LineupPlan explained(Target.Week target, LineupPlanner.LineupPlan plan,
            Instant now, AnswerDelivery delivery) {
        UserWeek team = target.team();
        List<StartSitReasons.Call> calls = plan.swaps().stream()
                .filter(swap -> !messageSaysWhyHeSits(team, swap.sitId()))
                .map(swap -> new StartSitReasons.Call(player(team, swap.startId()),
                        player(team, swap.sitId()), swap.gain()))
                .toList();
        Map<String, String> byStarter = reasons.explain(calls, RunKind.LINEUP_REASONS,
                team.league(), OptionalInt.of(target.number()), now, delivery);
        return plan.withSwaps(plan.swaps().stream()
                .map(swap -> swap.withReason(byStarter.get(swap.startId())))
                .toList());
    }

    private static boolean messageSaysWhyHeSits(UserWeek team, String sitId) {
        return !team.canPlay(sitId);
    }

    private static StartSitReasons.Player player(UserWeek team, String playerId) {
        return new StartSitReasons.Player(playerId, team.name(playerId),
                team.position(playerId).orElse(null), team.team(playerId),
                team.points(playerId).map(points -> team.projection(playerId)),
                Map.of("injuryDesignation", team.health(playerId).name()));
    }

    /**
     * Prices one lineup change in the week the user asked about.
     *
     * @param week "next", a week number, or null or blank for this week
     */
    public ToolAnswer<LineupPlanner.WhatIf> whatIf(String week, Instant now, String start,
            String sit) {
        return switch (target(week)) {
            case Target.Rejected rejected -> ToolAnswer.unavailable(rejected.reason());
            case Target.Week target -> planner.whatIf(target.team(), now, start, sit);
        };
    }

    private Target target(String week) {
        return switch (loader.load()) {
            case SourceResult.Unavailable<UserWeek> unavailable -> unavailable(unavailable);
            case SourceResult.Ok<UserWeek> ok -> target(week, ok.value());
        };
    }

    private Target target(String week, UserWeek current) {
        OptionalInt thisWeek = current.week().weekNumber();
        if (thisWeek.isEmpty()) {
            return new Target.Rejected(
                    "I can't tell which NFL week it is right now, so I can't plan a lineup");
        }

        String asked = week == null ? "" : week.trim().toLowerCase(Locale.ROOT);
        int number;
        if (THIS.contains(asked)) {
            number = thisWeek.getAsInt();
        } else if (NEXT.equals(asked)) {
            number = thisWeek.getAsInt() + 1;
        } else if (asked.matches("\\d{1,2}")) {
            number = Integer.parseInt(asked);
        } else {
            return new Target.Rejected(("I can't tell which week \"%s\" means. Ask about this "
                    + "week, next week or a week number").formatted(week));
        }

        if (number < thisWeek.getAsInt()) {
            return new Target.Rejected(
                    "week %d is already over, so there's no lineup left to set for it"
                            .formatted(number));
        }
        if (number == thisWeek.getAsInt()) {
            return finished(current)
                    ? load(number + 1, number)
                    : withProjections(new Target.Week(current, number, null));
        }
        return load(number, null);
    }

    private Target load(int number, Integer finishedWeek) {
        if (number > GameWeek.LAST_NFL_WEEK) {
            return new Target.Rejected(
                    "the regular season ends in week %d, and I only plan lineups up to then"
                            .formatted(GameWeek.LAST_NFL_WEEK));
        }
        return switch (loader.load(number)) {
            case SourceResult.Unavailable<UserWeek> unavailable -> unavailable(unavailable);
            case SourceResult.Ok<UserWeek> ok ->
                withProjections(new Target.Week(ok.value(), number, finishedWeek));
        };
    }

    private static Target withProjections(Target.Week target) {
        boolean unpublished = target.team().week().projections()
                .map(table -> !table.projectsAnyone())
                .orElse(false);
        return unpublished
                ? new Target.Rejected(("Sleeper hasn't published week %d projections yet, so I "
                        + "can't plan that lineup. Ask me again closer to the week")
                        .formatted(target.number()))
                : target;
    }

    private static boolean finished(UserWeek team) {
        List<SleeperAdapter.Game> schedule = team.week().games()
                .map(GameWeek::schedule)
                .orElse(List.of());
        return !schedule.isEmpty() && schedule.stream().allMatch(GameWeek::complete);
    }

    private static Target unavailable(SourceResult.Unavailable<UserWeek> unavailable) {
        return new Target.Rejected("%s: %s".formatted(unavailable.source(), unavailable.reason()));
    }
}
