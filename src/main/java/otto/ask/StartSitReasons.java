package otto.ask;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import otto.advice.AdviceAnswer;
import otto.advice.AdviceCheck;
import otto.advice.AdviceForm;
import otto.advice.AdvicePrompt;
import otto.advice.AdviceRule;
import otto.advice.AnswerDelivery;
import otto.advice.BundlePlayer;
import otto.advice.CheckedAdvice;
import otto.advice.EvidenceBundle;
import otto.advice.EvidenceItem;
import otto.advice.FriendVoice;
import otto.advice.RankConvention;
import otto.advice.RecordedForms;
import otto.analytics.PlayerAnalytics;
import otto.format.TelegramHtml;
import otto.lineup.ProjectionTable;
import otto.records.Candidate;
import otto.records.DecisionRecord;
import otto.records.Outcome;
import otto.records.RunKind;
import otto.sleeper.SleeperAdapter;

/**
 * Explains start-over-sit calls that code has already made, from everything
 * {@link PlayerAnalytics} holds about both players. The model can't change a
 * call.
 */
@Component
class StartSitReasons implements RecordedForms {

    private static final int MAX_LENGTH_PER_CALL = 240;

    private static final String CALL_PREFIX = "call-";

    private static final String START = "start";

    private static final String SIT = "sit";

    private static final Logger log = LoggerFactory.getLogger(StartSitReasons.class);

    private static final String INSTRUCTIONS = AdvicePrompt.preamble("about whom to start",
            AdvicePrompt.Naming.LISTED_BY_FULL_NAME) + """

            Code has already made each call in the "call-" items, and the user reads the
            call and its projected points right above your reason. Never change a call,
            add one, repeat it or argue against it. Give the reason and never an order such
            as "start", "play", "sit" or "bench" with a player's name.

            """ + AdvicePrompt.DECIDING_FACTS + """
            Explain each call with the one fact that best separates the two players, such
            as a growing role, a bigger share of his team's work, a much easier matchup, a
            team implied for far more points or bad weather in one game, and say what it
            means for this week. Add a second fact only when it changes how safe the call
            is, such as a strong reason to start the player who sits.
            When nothing beyond the projection stands out, say so. Never mention a game
            the schedule doesn't list.
            These examples show how to choose; never use them as facts.
            A clear reason: "Player A is the better start because his share of the carries
            keeps growing."
            A reason with a catch: "Player A is the safer start, even though Player B has
            the easier matchup."
            Nothing stands out: "The projection is the only thing separating Player A and
            Player B."

            """ + RankConvention.ADVICE_RULES + FriendVoice.RULE + """
            Lay the message out as one line for each call, in the order of the calls, with
            no blank line, bullet or heading. Each line is one or two short sentences that
            name the "start" player by full name and nobody from another call. Never write a
            confidence label such as High or Medium. Stay under "maxLength" characters.
            The call is already the answer the user asked for, so open each line with the
            reason, never with "Start", and bold nothing. Leave projected points out unless
            the projection is the only thing separating the two players.
            """ + AdvicePrompt.answerShape(AdvicePrompt.Naming.LISTED_BY_FULL_NAME);

    private final PlayerAnalytics analytics;
    private final CheckedAdvice advice;
    private final AdviceForm<AdviceAnswer> form;

    StartSitReasons(PlayerAnalytics analytics, CheckedAdvice advice, AdviceCheck check) {
        this.analytics = analytics;
        this.advice = advice;
        this.form = AdviceForm.of("start-sit-reasons", INSTRUCTIONS, (bundle, reply) -> {
            AdviceCheck.Verdict<AdviceAnswer> verdict = check.check(bundle, reply);
            return verdict instanceof AdviceCheck.Verdict.Passed<AdviceAnswer> passed
                    ? AdviceCheck.Verdict.checked(passed.answer(),
                            Stream.concat(
                                    AdviceRule.LAYOUT.broken(misplacedLines(bundle,
                                            passed.answer().message())).stream(),
                                    AdviceCheck.misattributed(bundle, passed.answer()).stream())
                                    .toList())
                    : verdict;
        });
    }

    @Override
    public Optional<AdviceForm<?>> formFor(DecisionRecord record) {
        return record.kind() == RunKind.LINEUP_REASONS
                || record.kind() == RunKind.PLAYER_COMPARISON
                ? Optional.of(form) : Optional.empty();
    }

    record Player(String playerId, String name, String position, String team,
            Optional<String> projection, Map<String, String> notes) {
    }

    record Call(Player start, Player sit, String signedGain) {
    }

    /**
     * Has the model explain the calls.
     *
     * <p>Side effects: with at least one call and readable facts, one or two
     * model calls and one Decision Record of the given kind, whatever the
     * outcome.
     *
     * @return each reason as Telegram HTML by the id of the player it starts;
     *        empty when the stored facts can't be read, no model answered or
     *        the reasons failed their checks
     */
    Map<String, String> explain(List<Call> calls, RunKind kind, SleeperAdapter.League league,
            OptionalInt week, Instant now, AnswerDelivery delivery) {
        if (calls.isEmpty()) {
            return Map.of();
        }
        EvidenceBundle bundle;
        try {
            bundle = bundle(calls, week, now);
        } catch (RuntimeException e) {
            log.error("Cannot read the facts behind the start and sit calls; sending them without reasons", e);
            return Map.of();
        }
        List<Candidate> candidates = calls.stream()
                .flatMap(call -> Stream.of(
                        new Candidate(call.start().playerId(), call.start().name(), true,
                                "the player to start"),
                        new Candidate(call.sit().playerId(), call.sit().name(), false,
                                "the player to sit")))
                .toList();
        CheckedAdvice.Checked checked = advice.write(bundle, form,
                new CheckedAdvice.Run("start-sit-", List.of(league.leagueId()), kind, league,
                        candidates, "start and sit reasons"), now, delivery);
        return switch (checked.outcome()) {
            case Outcome.Sent sent -> byStarter(calls, sent.message());
            case Outcome.HandedToChat handed -> byStarter(calls, handed.message());
            default -> Map.of();
        };
    }

    private static Map<String, String> byStarter(List<Call> calls, String message) {
        List<String> lines = lines(message);
        return IntStream.range(0, calls.size()).boxed().collect(Collectors.toMap(
                index -> calls.get(index).start().playerId(), lines::get));
    }

    private EvidenceBundle bundle(List<Call> calls, OptionalInt week, Instant now) {
        PlayerAnalytics.Week facts = analytics.forWeek(week, now);
        List<EvidenceItem> evidence = new ArrayList<>();
        List<BundlePlayer> players = new ArrayList<>();
        for (Call call : calls) {
            evidence.add(new EvidenceItem(CALL_PREFIX + (evidence.size() + 1), "otto:lineup",
                    Optional.empty(), now, "projected points in league scoring",
                    Map.of(START, call.start().name(), SIT, call.sit().name(),
                            "projectedGain", call.signedGain())));
            for (Player player : List.of(call.start(), call.sit())) {
                players.add(new BundlePlayer(player.playerId(), player.name(),
                        player.projection()));
                evidence.add(about(player, now));
                evidence.addAll(facts.about(player.playerId(), player.name(),
                        player.position(), player.team()).evidence());
            }
        }
        return new EvidenceBundle("Explain each start-over-sit call in one line.", evidence,
                players, List.of(), true, Optional.empty(), MAX_LENGTH_PER_CALL * calls.size(),
                Optional.empty(), List.of(), List.of());
    }

    private static EvidenceItem about(Player player, Instant now) {
        Map<String, String> facts = new LinkedHashMap<>(player.notes());
        facts.put("player", player.name());
        facts.put("projectedPoints", player.projection().orElse(ProjectionTable.NO_PROJECTION));
        return new EvidenceItem("player-" + player.playerId(), "sleeper:players-and-projections",
                Optional.empty(), now, "projected points this week in league scoring", facts);
    }

    private static List<String> misplacedLines(EvidenceBundle bundle, String message) {
        List<Map<String, String>> calls = bundle.evidence().stream()
                .filter(item -> item.id().startsWith(CALL_PREFIX))
                .map(EvidenceItem::facts)
                .toList();
        List<String> lines = lines(message);
        if (lines.size() != calls.size()) {
            return List.of("Write exactly %d line%s, one for each call; the message has %d."
                    .formatted(calls.size(), calls.size() == 1 ? "" : "s", lines.size()));
        }
        return IntStream.range(0, lines.size()).boxed()
                .flatMap(index -> misplaced(index, TelegramHtml.words(lines.get(index)), calls))
                .toList();
    }

    private static Stream<String> misplaced(int index, String line,
            List<Map<String, String>> calls) {
        Map<String, String> call = calls.get(index);
        Stream<String> starterMissing = line.contains(call.get(START)) ? Stream.of()
                : Stream.of("Line %d must name %s, the player that call starts, by full name."
                        .formatted(index + 1, call.get(START)));
        Stream<String> callReversed = !reverses(line, call.get(START), call.get(SIT)) ? Stream.of()
                : Stream.of("Line %d must not tell the user to start %s or to sit %s."
                        .formatted(index + 1, call.get(SIT), call.get(START)));
        Set<String> ownSurnames = Set.of(BundlePlayer.surname(call.get(START)),
                BundlePlayer.surname(call.get(SIT)));
        Stream<String> fromOtherCalls = calls.stream()
                .filter(other -> other != call)
                .flatMap(other -> Stream.of(other.get(START), other.get(SIT)))
                .filter(name -> line.contains(name)
                        || !ownSurnames.contains(BundlePlayer.surname(name))
                                && Pattern.compile("\\b%s\\b".formatted(
                                        Pattern.quote(BundlePlayer.surname(name))))
                                        .matcher(line).find())
                .map(name -> "Line %d must not name %s, who is in another call."
                        .formatted(index + 1, name));
        return Stream.of(starterMissing, callReversed, fromOtherCalls).flatMap(part -> part);
    }

    private static boolean reverses(String line, String start, String sit) {
        return ordered(line, "(?<!n[’']t |not |never |reason to )", "start|starting|play", sit)
                || ordered(line, "(?<!n[’']t |not |never )", "sit|sitting|bench|benching", start)
                || ordered(line, "(?<=n[’']t |not |never )", "start|play", start)
                || told(line, sit, "start|starts|play")
                || told(line, start, "sit|be benched");
    }

    private static boolean ordered(String line, String before, String verbs, String player) {
        return Pattern.compile("(?iU)%s\\b(?:%s)\\b:?\\s+(?:(?:QB|RB|WR|TE|K|your|the|guy)\\s+){0,3}%s"
                .formatted(before, verbs, named(player))).matcher(line).find();
    }

    private static boolean told(String line, String player, String verbs) {
        return Pattern.compile("(?iU)%s\\s+(?:(?:should|must|has to|needs to|ought to)\\s+)?(?:%s)\\b"
                .formatted(named(player), verbs)).matcher(line).find();
    }

    private static String named(String player) {
        return "(?:%s|(?:St\\.\\s+)?\\b%s\\b)".formatted(Pattern.quote(player),
                Pattern.quote(BundlePlayer.surname(player)));
    }

    private static List<String> lines(String message) {
        return TelegramHtml.normalize(message).lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .map(TelegramHtml::normalize)
                .toList();
    }
}
