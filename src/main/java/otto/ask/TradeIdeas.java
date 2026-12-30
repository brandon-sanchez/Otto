package otto.ask;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import otto.advice.AdviceAnswer;
import otto.advice.AdviceCheck;
import otto.advice.AdviceForm;
import otto.advice.AdvicePrompt;
import otto.advice.AdviceRule;
import otto.advice.AnswerDelivery;
import otto.advice.BundlePlayer;
import otto.advice.CheckFailure;
import otto.advice.CheckedAdvice;
import otto.advice.EvidenceBundle;
import otto.advice.FriendVoice;
import otto.advice.RankConvention;
import otto.advice.RecordedForms;
import otto.advice.ToolAnswer;
import otto.analytics.PlayerAnalytics;
import otto.format.TelegramHtml;
import otto.habits.HabitLean;
import otto.habits.HabitService;
import otto.league.LeagueWeek;
import otto.matchup.Position;
import otto.offers.Offer;
import otto.offers.TradeOffers;
import otto.offers.TradeShape;
import otto.records.Candidate;
import otto.records.DecisionRecord;
import otto.records.RunKind;
import otto.sleeper.SourceResult;
import otto.trade.TradeWindow;
import otto.trade.TradeWindows;

/**
 * Answers "what trades should I make and why?" in chat with named
 * offers. {@link TradeOffers} finds and prices each offer, the model
 * explains them in one message, and {@link AdviceCheck} holds every name
 * and number to the evidence first. A message that pins a player on the
 * wrong manager's offer fails the check too, and so does one that names
 * the user's habits, which only tilt the search. Once trades are closed,
 * by the deadline or by the commissioner, there are no offers: the answer
 * is the weaknesses read, which says trades are closed and points to
 * waivers.
 */
@Component
public class TradeIdeas implements RecordedForms {

    /** Telegram's limit is 4096 characters; this keeps a long list inside it. */
    private static final int LONGEST = 4000;

    private static final int INTRO_LENGTH = 400;

    private static final int LENGTH_PER_OFFER = 550;

    private static final String RUN_ID_PREFIX = "trade-ideas-";

    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+");

    private static final String INSTRUCTIONS = AdvicePrompt.preamble(
            "about trades they could offer", AdvicePrompt.Naming.LISTED_BY_FULL_NAME)
            + RankConvention.ADVICE_RULES + FriendVoice.RULE + QuietHabits.RULE + """

            When "trade-deadline" is present, open with it. Then give each "offer-" item
            in order, numbered 1, 2, 3, with a blank line between offers, laid out as:
            1. Send to <b>manager</b>
            You give: what "youGive" says, in those words
            You get: what "youGet" says, in those words
            Then leave a blank line and explain the deal in two or three short sentences
            in your own words. Say how it helps the user, from the "helpsYou" facts and
            "yourLineup". Then say why that manager would say yes, from the "why" facts
            and "partnerDirection", naming the manager. When an offer has "playoffWeeks",
            add it with its weeks, opponents and ranks exactly as written. Write each
            offer's explanation fresh; no two should follow the same pattern. When
            a player in the offer has a buy-low or sell-high item, say so in a clause and
            why. When a player in the offer has an "injury-" item, say what he is worth
            while hurt from its "worth", give his timeline exactly as its "timeline" states
            it, naming who reported it, and say why the timing suits both sides from its
            "timing". Never give a return date the item doesn't state. Keep each player
            with the offer and manager the evidence puts him in. When "found" says only
            some offers fit, say so in one sentence. Never claim to send or accept a trade.
            Never write a confidence label such as High or Medium. Stay under "maxLength"
            characters.
            """ + TradeIdeaEvidence.PLAYER_FACTS_RULE
            + AdvicePrompt.answerShape(AdvicePrompt.Naming.LISTED_BY_FULL_NAME);

    private static final CheckedAdvice.Fallbacks FALLBACKS = new CheckedAdvice.Fallbacks(
            "I cannot reach my language model to explain these trade ideas right now",
            "I found trade offers, but my explanation failed its fact check twice, so I am "
                    + "holding it back rather than risk a wrong name or figure");

    private final UserWeekLoader loader;
    private final TradeOffers offers;
    private final TeamWeaknesses weaknesses;
    private final HabitService habits;
    private final TradeWindows tradeWindows;
    private final PlayerAnalytics analytics;
    private final CheckedAdvice advice;
    private final AdviceForm<AdviceAnswer> form;

    public TradeIdeas(UserWeekLoader loader, TradeOffers offers, TeamWeaknesses weaknesses,
            HabitService habits, TradeWindows tradeWindows, PlayerAnalytics analytics,
            CheckedAdvice advice, AdviceCheck check) {
        this.loader = loader;
        this.offers = offers;
        this.weaknesses = weaknesses;
        this.habits = habits;
        this.tradeWindows = tradeWindows;
        this.analytics = analytics;
        this.advice = advice;
        this.form = form(check);
    }

    @Override
    public Optional<AdviceForm<?>> formFor(DecisionRecord record) {
        return record.kind() == RunKind.TRADE_IDEAS ? Optional.of(form) : Optional.empty();
    }

    /**
     * The checked answer.
     *
     * @param message the checked text, which the user receives word for
     *        word unless the chat model gathered other tool results for
     *        the same question
     */
    public record Answer(String message) {
    }

    /**
     * Finds trade offers and has the model explain them.
     *
     * <p>Side effects: the habit capture's reads, the reads
     * {@link TradeOffers#find} makes, one or two model calls, and one
     * Decision Record of kind {@link RunKind#TRADE_IDEAS} whatever the
     * outcome. Once trades are closed, the weaknesses answer's reads and
     * its Decision Record instead.
     *
     * @param count how many offers the user asked for; null for the default of
     *        {@link TradeOffers#DEFAULT_COUNT}, or when the user asked for more
     *        without a number
     * @param shown how many offers the user has already seen when the user asks for
     *        more; null otherwise
     * @param shape the shape the user asked for, such as "3-for-2"; null for
     *        the default shapes. A side of more than
     *        {@link TradeShape#MOST_PIECES} pieces is answered as
     *        unavailable
     * @param delivery how a checked message reaches the user, which the
     *        Decision Record keeps as its outcome
     * @return the checked message, or why there is none in plain words
     */
    public ToolAnswer<Answer> answer(Integer count, Integer shown, String shape,
            String position, Instant now, AnswerDelivery delivery) {
        if (shown != null && count == null) {
            return ToolAnswer.unavailable(("the user has seen %d trade ideas and asked for "
                    + "more without saying how many: ask how many more they want, then call "
                    + "again with that count").formatted(shown));
        }
        if (count != null && count < 1) {
            return ToolAnswer.unavailable("ask for at least one trade idea");
        }
        Optional<Position> target = Position.parse(position);
        if (position != null && !position.isBlank() && target.isEmpty()) {
            return ToolAnswer.of(new Answer("I can look for upgrades at QB, RB, WR or TE."));
        }
        Optional<Position> positionInShape = Position.parse(shape);
        if (positionInShape.isPresent() && (target.isEmpty() || target.equals(positionInShape))) {
            target = positionInShape;
            shape = null;
        }
        if (TradeShape.tooLarge(shape)) {
            return ToolAnswer.unavailable(("the user asked for a %s trade, and I build trades "
                    + "of up to %d players a side: say that plainly, and offer to build one "
                    + "that size or smaller").formatted(shape.strip(), TradeShape.MOST_PIECES));
        }
        Optional<TradeShape> asked = Optional.ofNullable(shape).filter(text -> !text.isBlank())
                .map(TradeShape::parse)
                .orElse(Optional.empty());
        if (shape != null && !shape.isBlank() && asked.isEmpty()) {
            return ToolAnswer.unavailable(("\"%s\" is not a trade shape I can read; write it "
                    + "as how many you give for how many you get, such as 3-for-2")
                    .formatted(shape));
        }
        TradeOffers.Request request = new TradeOffers.Request(
                count == null ? TradeOffers.DEFAULT_COUNT : count,
                shown == null ? 0 : Math.max(0, shown), asked, HabitLean.NONE, target);
        return switch (loader.leagueWeek()) {
            case SourceResult.Ok<LeagueWeek> ok -> answer(ok.value(), request, now, delivery);
            case SourceResult.Unavailable<LeagueWeek> unavailable -> ToolAnswer.of(new Answer(
                    "snapshot".equals(unavailable.source())
                            ? "I don’t have a roster snapshot for this league yet."
                            : "I couldn’t load your league from Sleeper to build trade offers."));
        };
    }

    private ToolAnswer<Answer> answer(LeagueWeek league, TradeOffers.Request request,
            Instant now, AnswerDelivery delivery) {
        TradeWindow window = tradeWindows.read(league);
        Optional<String> closed = window.closedBecause();
        if (closed.isPresent()) {
            ToolAnswer<TeamWeaknesses.Answer> read = weaknesses.answer(null,
                    LeaguePick.CHOSEN, now, delivery);
            String message = read.facts() == null
                    ? StringUtils.capitalize(closed.get()) + "."
                    : read.facts().message();
            return ToolAnswer.of(new Answer(message));
        }
        HabitLean lean = habits.lean(league.league(), league.snapshot(), league.week(), now);
        return switch (offers.find(league, new TradeOffers.Request(request.count(),
                request.skip(), request.shape(), lean, request.target()), now)) {
            case SourceResult.Unavailable<TradeOffers.Ideas> unavailable ->
                ToolAnswer.of(new Answer(StringUtils.capitalize(unavailable.reason()) + "."));
            case SourceResult.Ok<TradeOffers.Ideas> ideas when ideas.value().offers().isEmpty() ->
                ToolAnswer.of(new Answer(request.skip() > 0
                        ? "I couldn't find any more deals that help your team and give the "
                                + "other manager a reason to say yes."
                        : request.target().map(position -> "I couldn't find a deal to upgrade your "
                                + position.plural() + " that the other manager might accept.")
                                .orElse("I couldn't find a deal that helps your team and gives the "
                                        + "other manager a reason to say yes right now.")));
            case SourceResult.Ok<TradeOffers.Ideas> ideas -> explain(league, request,
                    ideas.value().offers(), window, lean, now, delivery);
        };
    }

    private ToolAnswer<Answer> explain(LeagueWeek league, TradeOffers.Request request,
            List<Offer> found, TradeWindow window, HabitLean lean, Instant now,
            AnswerDelivery delivery) {
        int maxLength = Math.min(LONGEST, INTRO_LENGTH + LENGTH_PER_OFFER * found.size());
        TradeIdeaEvidence.Facts facts = new TradeIdeaEvidence.Facts(league.league().name(),
                found, request.count(), request.skip(), request.shape().map(TradeShape::words),
                window.note());
        EvidenceBundle bundle = QuietHabits.add(
                TradeIdeaEvidence.bundle(facts, TradeIdeaEvidence.playerItems(found, league,
                        analytics.forWeek(league.week().weekNumber(), now)), maxLength, now),
                lean, now);
        return advice.write(bundle, form, new CheckedAdvice.Run(RUN_ID_PREFIX,
                        List.of(league.league().leagueId()), RunKind.TRADE_IDEAS,
                        league.league(), candidates(found), "explanation"), now, delivery,
                        () -> TradeIdeaEvidence.verifiedMessage(facts))
                .answer(Answer::new, FALLBACKS);
    }

    /**
     * The advice check, plus one rule of its own: a sentence that names
     * one manager may name only the players in that manager's offers, so
     * an offer can never ask for a player the partner doesn't have.
     */
    private static AdviceForm<AdviceAnswer> form(AdviceCheck check) {
        return AdviceForm.of("trade-ideas", INSTRUCTIONS, (bundle, reply) -> {
            AdviceCheck.Verdict<AdviceAnswer> verdict =
                    QuietHabits.failHabitMentions(check.check(bundle, reply));
            Optional<AdviceAnswer> answer = switch (verdict) {
                case AdviceCheck.Verdict.Passed<AdviceAnswer> passed ->
                    Optional.of(passed.answer());
                case AdviceCheck.Verdict.Failed<AdviceAnswer> failed -> failed.answer();
            };
            if (answer.isEmpty()) {
                return verdict;
            }
            List<CheckFailure> failures = new ArrayList<>(verdict.failures());
            failures.addAll(AdviceRule.OFFERS.broken(misplaced(bundle,
                    TelegramHtml.words(answer.get().message()))));
            return AdviceCheck.Verdict.checked(answer.get(), failures);
        });
    }

    private static List<String> misplaced(EvidenceBundle bundle, String message) {
        Map<String, Set<String>> traded = TradeIdeaEvidence.playersByManager(bundle);
        List<String> failures = new ArrayList<>();
        for (String sentence : SENTENCE_END.split(message)) {
            List<String> managers = traded.keySet().stream()
                    .filter(sentence::contains).toList();
            if (managers.size() != 1) {
                continue;
            }
            String manager = managers.getFirst();
            Set<String> theirs = traded.get(manager);
            bundle.players().stream()
                    .map(BundlePlayer::fullName)
                    .filter(sentence::contains)
                    .filter(name -> !theirs.contains(name))
                    .forEach(name -> failures.add(("%s is in no offer to %s, so don't put "
                            + "him in one; keep each player with the manager the evidence "
                            + "gives him").formatted(name, manager)));
        }
        return failures;
    }

    private static List<Candidate> candidates(List<Offer> found) {
        List<Candidate> candidates = new ArrayList<>();
        for (int index = 0; index < found.size(); index++) {
            Offer offer = found.get(index);
            candidates.add(new Candidate("offer-" + (index + 1), "%s gets %s for %s".formatted(
                    offer.partner(), names(offer.gives()), names(offer.gets())), true,
                    offer.kind().name() + " " + offer.shape().words()));
        }
        return candidates;
    }

    private static String names(List<Offer.Piece> pieces) {
        return String.join(" and ", pieces.stream().map(Offer.Piece::name).toList());
    }
}
