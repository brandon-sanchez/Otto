package otto.ask;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import otto.advice.AdviceAnswer;
import otto.advice.AdviceCheck;
import otto.advice.AdviceForm;
import otto.advice.AdvicePrompt;
import otto.advice.AnswerDelivery;
import otto.advice.BundlePlayer;
import otto.advice.CheckedAdvice;
import otto.advice.EvidenceBundle;
import otto.advice.EvidenceItem;
import otto.advice.FriendVoice;
import otto.advice.RecordedForms;
import otto.advice.ToolAnswer;
import otto.ceiling.BoomLine;
import otto.ceiling.Ceiling;
import otto.check.WeekFacts;
import otto.directory.DirectoryPlayer;
import otto.directory.PlayerLookup;
import otto.lineup.LeagueScoring;
import otto.nflverse.NflverseStore;
import otto.nflverse.WeeklyStats;
import otto.records.Candidate;
import otto.records.DecisionRecord;
import otto.records.RunKind;
import otto.sleeper.SleeperAdapter;

/**
 * The deterministic core behind the ceiling question: how often one
 * player has a boom week and how low his bad weeks go, worked out from
 * this week's projection and explained by the model under the
 * {@link AdviceCheck}. Past boom weeks travel beside the estimate as
 * history and never feed it.
 */
@Component
public class PlayerCeiling implements RecordedForms {

    private static final int MAX_LENGTH = 600;

    private static final String RUN_ID_PREFIX = "ceiling-";

    private static final String INSTRUCTIONS = AdvicePrompt.preamble("about a player",
            AdvicePrompt.Naming.LISTED_BY_FULL_NAME) + """

            Say how high the player can score and how low a bad week goes, in three
            short parts with a blank line between them:
            1. The range most of his weeks land in, from "typicalWeek", with the range in
               bold.
            2. How high a big week goes and how low a bad week goes, from "bigWeek" and
               "badWeek", on one or two lines.
            3. His chance of a huge week, from "hugeWeekChance" and "hugeWeek", with the
               chance in bold, in one short sentence a friend would say, such as "He has
               a <b>N%</b> shot at a top-12 RB week (P points or more)", using the chance,
               the finish and the points as the evidence writes them.
            You may compare him to a kind of player in words, such as a steady receiver,
            but never with a number the evidence lacks. A "history-" item is what he has
            already done: add it only as a last line after a blank line, as plain fact,
            and never give it as a reason the chance is higher or lower. Never write a
            confidence label such as High or Medium. Stay under "maxLength" characters.
            """ + FriendVoice.RULE
            + AdvicePrompt.answerShape(AdvicePrompt.Naming.LISTED_BY_FULL_NAME);

    private final UserWeekLoader loader;
    private final PlayerLookup lookup;
    private final NflverseStore nflverse;
    private final CheckedAdvice advice;
    private final AdviceForm<AdviceAnswer> form;

    public PlayerCeiling(UserWeekLoader loader, PlayerLookup lookup, NflverseStore nflverse,
            CheckedAdvice advice, AdviceCheck check) {
        this.loader = loader;
        this.lookup = lookup;
        this.nflverse = nflverse;
        this.advice = advice;
        this.form = AdviceForm.of("player-ceiling", INSTRUCTIONS, check::check);
    }

    @Override
    public Optional<AdviceForm<?>> formFor(DecisionRecord record) {
        return record.kind() == RunKind.PLAYER_CEILING ? Optional.of(form) : Optional.empty();
    }

    /**
     * The checked explanation of one player's ceiling and floor.
     *
     * @param message the checked text, which the user receives word for
     *        word unless the chat model gathered other tool results for
     *        the same question
     */
    public record Answer(String player, String message) {
    }

    /**
     * Estimates a player's ceiling and floor and has the model explain it.
     *
     * <p>Side effects: one or two model calls, and one Decision Record of
     * kind {@link RunKind#PLAYER_CEILING} whatever the outcome.
     *
     * @param reference the player, by name or Sleeper player id
     * @param delivery how a checked message reaches the user, which the
     *        Decision Record keeps as its outcome
     * @return the checked message, or why there is none: the player is
     *         unknown, has no projection this week, plays a position
     *         without a boom line, or the explanation failed its checks
     */
    public ToolAnswer<Answer> explain(String reference, Instant now,
            AnswerDelivery delivery) {
        return switch (lookup.find(reference)) {
            case PlayerLookup.Match.NotFound notFound -> ToolAnswer.unavailable(notFound.reason());
            case PlayerLookup.Match.Found found -> ToolAnswer.from(loader.league(),
                    league -> ToolAnswer.from(loader.week(),
                            week -> explain(found.player(), league, week, now, delivery)));
        };
    }

    private ToolAnswer<Answer> explain(DirectoryPlayer player, SleeperAdapter.League league,
            WeekFacts week, Instant now, AnswerDelivery delivery) {
        Optional<Double> projection = week.projections()
                .flatMap(table -> table.points(player.playerId(), player.position()));
        if (projection.isEmpty()) {
            return ToolAnswer.unavailable(noProjection(player, week));
        }
        Optional<Ceiling> ceiling = Ceiling.estimate(player.position(), projection.get(),
                week.scoring());
        if (ceiling.isEmpty()) {
            return ToolAnswer.unavailable(("I estimate boom weeks for quarterbacks, running "
                    + "backs, receivers and tight ends with a projection above zero, so I "
                    + "have no ceiling for %s").formatted(player.fullName()));
        }
        EvidenceBundle bundle = bundle(player, ceiling.get(), week.scoring(), now);
        return advice.write(bundle, form, new CheckedAdvice.Run(RUN_ID_PREFIX,
                        List.of(player.playerId()), RunKind.PLAYER_CEILING, league,
                        List.of(new Candidate(player.playerId(), player.fullName(), true,
                                "the player the user asked about")), "explanation"), now,
                        delivery)
                .answer(message -> new Answer(player.fullName(), message), fallbacks(player));
    }

    private static String noProjection(DirectoryPlayer player, WeekFacts week) {
        boolean onBye = week.games()
                .map(games -> games.onBye(player.team()))
                .orElse(false);
        return onBye
                ? ("%s is on bye this week, and his ceiling comes from this week's "
                        + "projection, so I cannot estimate it now").formatted(player.fullName())
                : ("I have no projection for %s this week, so I cannot estimate his ceiling")
                        .formatted(player.fullName());
    }

    private static CheckedAdvice.Fallbacks fallbacks(DirectoryPlayer player) {
        return new CheckedAdvice.Fallbacks(
                "I cannot reach my language model to explain %s's ceiling right now"
                        .formatted(player.fullName()),
                ("I worked out %s's ceiling, but I could not check my explanation of it "
                        + "against the numbers, so I am holding it back rather than risk a "
                        + "wrong figure").formatted(player.fullName()));
    }

    private EvidenceBundle bundle(DirectoryPlayer player, Ceiling ceiling, LeagueScoring scoring,
            Instant now) {
        List<EvidenceItem> evidence = new ArrayList<>();
        evidence.add(new EvidenceItem("ceiling-" + player.playerId(), "otto:ceiling",
                Optional.empty(), now, "estimate from this week's projection",
                Map.of(
                        "player", player.fullName(),
                        "projection", "%s points this week".formatted(
                                decimal(ceiling.projection())),
                        "hugeWeek", "a finish of %s or better, which is %s points or more in "
                                .formatted(ceiling.boomLine().rank(),
                                        decimal(ceiling.boomLine().points()))
                                + "this league's scoring",
                        "hugeWeekChance", "%d%%".formatted(
                                Math.round(100 * ceiling.boomChance())),
                        "typicalWeek", typicalWeek(ceiling),
                        "badWeek", badWeek(ceiling),
                        "bigWeek", "%d points or more about one week in ten"
                                .formatted(Math.round(ceiling.bigWeek())))));
        history(player, ceiling.boomLine(), scoring).ifPresent(evidence::add);
        return new EvidenceBundle(
                ("Explain how high %s can score in a big week and how low a bad week usually "
                        + "goes.").formatted(player.fullName()),
                evidence,
                List.of(new BundlePlayer(player.playerId(), player.fullName(),
                        Optional.of(decimal(ceiling.projection())))),
                List.of(),
                true,
                Optional.empty(),
                MAX_LENGTH,
                Optional.empty(),
                List.of(),
                List.of());
    }

    private static String typicalWeek(Ceiling ceiling) {
        long low = Math.round(ceiling.typicalLow());
        long high = Math.round(ceiling.typicalHigh());
        return low == 0
                ? "0 to %d points in about three weeks in four".formatted(high)
                : "%d to %d points in the middle half of his weeks".formatted(low, high);
    }

    private static String badWeek(Ceiling ceiling) {
        long floor = Math.round(ceiling.floor());
        return floor == 0
                ? "0 points or fewer at least one week in ten"
                : "%d points or fewer about one week in ten".formatted(floor);
    }

    private Optional<EvidenceItem> history(DirectoryPlayer player, BoomLine line,
            LeagueScoring scoring) {
        Optional<String> gsisId = nflverse.playerIds()
                .flatMap(ids -> ids.gsisFor(player.playerId()));
        Optional<WeeklyStats> stats = nflverse.weeklyStats();
        if (gsisId.isEmpty() || stats.isEmpty()) {
            return Optional.empty();
        }
        List<Double> scores = stats.get().rows().stream()
                .filter(row -> row.gsisId().equals(gsisId.get()))
                .flatMap(row -> scoring.price(row.stats(), player.position()).stream())
                .toList();
        long booms = scores.stream().filter(points -> points >= line.points()).count();
        String season = stats.get().priorSeasonFinal()
                ? "the %s season".formatted(stats.get().season())
                : "the %s season so far".formatted(stats.get().season());
        return Optional.of(new EvidenceItem("history-" + player.playerId(),
                "nflverse:weekly-stats", Optional.empty(), stats.get().checkedAt(),
                "what he has already done; it never changes the estimate",
                Map.of(
                        "player", player.fullName(),
                        "season", season,
                        "games", Integer.toString(scores.size()),
                        "hugeWeeks", Long.toString(booms))));
    }

    private static String decimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
