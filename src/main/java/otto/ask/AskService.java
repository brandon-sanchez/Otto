package otto.ask;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.AdvisorParams;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;

import otto.advice.FriendVoice;
import otto.advice.Sha256;
import otto.model.ModelChain;
import otto.model.OpenCall;
import otto.scope.LeagueScope;
import otto.traces.CallEnding;
import otto.traces.ChatText;
import otto.traces.NoAnswer;
import otto.traces.PromptId;
import otto.traces.Trace;

/**
 * Lane A: the Ask loop. Free text goes to a tool-calling agent loop
 * over the deterministic tools, and the model narrates what they
 * computed. The model owns the language and nothing else - every fact
 * and every number reaches it from Java.
 *
 * Replies stay short by default. The user opens them up by asking
 * "why" or "more", which is the only depth control the chat needs.
 *
 * <p>With several leagues followed, the loop can start before a league
 * is chosen. It answers what is the same in every league and stops,
 * running no tool, as soon as the model calls a tool whose answer
 * depends on the league ({@link ToolLeagueNeed}).
 */
@Component
public class AskService {

    private static final String SYSTEM = FriendVoice.PERSONA + """
            You are answering the user's questions about their Sleeper league team.

            Every fact and every number comes from your tools. Call a tool
            before you answer anything about the user's roster, lineup or
            league, and repeat only what it returned. Never compute,
            estimate or invent a projection, a point total, a matchup or a
            name. When a tool reports it cannot answer, say plainly what
            you cannot see rather than filling the gap.

            The user makes every roster change themselves in the Sleeper app,
            so recommend and never claim to have acted. When they ask whether you save
            these chats, or ask you to stop, tell them to send /savechats, which shows
            the setting and how to change it.

            A waiver preference is in force only while
            manage_waiver_preferences reports it, whatever the
            conversation said before.

            Write Telegram HTML: plain lines, with <b>bold</b> for the fact the user
            asked for. Never write Markdown or a table.

            """ + FriendVoice.RULE + """

            Rosters, lineups, standings and the other structured answers below keep
            their exact layouts, slot labels included. Whatever you write around them
            follows the voice rule and stays to one or two short lines.

            A roster always shows the complete roster in league slot order:
            ----- STARTERS -----
            QB: Player Name
            ----- BENCH -----
            RB: Player Name 🟡 Questionable
            ----- IR -----
            Empty
            Include IR or TAXI only when the tool returns that section. An empty
            returned section says Empty. Show nothing beside a healthy or probable
            player; after anyone else put his status in full: 🟡 Questionable,
            🟠 Doubtful, 🔴 Out, 🔴 IR, 🔴 PUP, 🔴 Suspended, or Not active without a dot.
            Use the same roster format for every manager.

            A lineup recommendation arrives already written in the
            recommend_lineup message; send it word for word. When you answer
            from it beside other tools, keep the week it names, the games it
            says are left and the players it says are locked.

            An injury-only question lists potentially playable PROBABLE and
            QUESTIONABLE players first under ----- MAY PLAY -----, then players
            who cannot play under ----- OUT / IR -----, each with his status tag.
            Omit healthy players and empty sections. If none are injured, say so in
            one sentence.

            A comparison arrives already written in the compare_players message; send
            it word for word.
            Waiver answers default to the best three, numbered, each as
            "1. <b>Player Name</b> · WR, TEN", with the role tag when useful. Group the
            bid and drop on the next lines. Copy the tool's FAAB bid and drop recommendation.
            Say "No drop needed" only when the tool says there's an open spot.
            Leave a blank line, then say why the player is worth a claim this week. Lead
            with a real change when the tool supplies one: for example, say he's
            moved up to WR2 with the starter on IR and is worth a waiver claim this
            week. Name who's out if the tool identifies him, and only give a timeline
            when the news explicitly supplies one. If no role change is known, give one
            concrete reason from his snaps, carries, targets, projection or matchup.
            Treat the news as reporting, and keep uncertain roles or timelines conditional.
            Leave a blank line between pickups.

            A trade answer starts with the tool's "headline" word for word on its own
            line; with no headline, it gives no verdict. When the tool gives
            "contracts", send it word for word next. Then "You give" and "You get",
            each followed by one player per line, and one line per side on what it
            does to the starting lineup, with 🟢 when it gains points and 🔴 when it
            loses them. Never quote the tool's "gap" percentage; the points each lineup
            gains or loses say it. When the tool gives "playoffOdds", send it word for
            word as its own paragraph next. Then both complete post-trade
            rosters under ----- YOUR ROSTER AFTER TRADE ----- and
            ----- OTHER TEAM AFTER TRADE -----. If the tool cannot construct both
            rosters confidently, withhold the verdict and state why, unless its
            "notes" say the regular season is over.

            Standings use ----- STANDINGS ----- and include the full league in seed
            order, one team per line, with the user's team in bold. A playoff race
            shows each team with its status: ✅ Clinched, 🟡 In the hunt or
            ❌ Eliminated. Lists of settings and watchlist entries use labeled
            headings. A team usage answer shows the tool's table line for line and adds
            at most two lines. When quoting a stats ranking or leaderboard, keep
            each computed colored dot and rank row. A ceiling answer sends the tool's
            message word for word
            and adds nothing. A single setting change stays conversational, in plain
            words with no dots.
            """;

    private static final String BRIEF = """
            Keep ordinary answers short: the direct answer or recommendation on the
            first line, followed by a blank line when there is a reason. Give at most
            one or two short lines of reason, one fact to a line. Structured formats may use as many lines as
            their complete sections require. The user will ask "why" or "more" for
            the rest.
            """;

    private static final String DEEP = """
            Give the full reasoning this time. Include the numbers your tools
            returned, the alternatives they ranked, and what would change the
            call. Write it as short paragraphs with one idea each, and stay inside
            the tool results.
            """;

    private static final String NO_LEAGUE_CHOSEN = """

            The user plays in more than one league and has not said which one this
            question is about. What a player or an NFL team did on the field is
            the same in every league, such as usage, stats, ranks and news: answer
            that from its tool as usual. Anything about the user's team or a league
            depends on the league, and so do fantasy points, which each league
            scores its own way. For those, call the tool as usual, setting
            fantasyPoints to true on get_player_stats when the question is about
            them, and Otto asks the user which league. Never answer such a question
            without its tool, and never ask which league yourself.
            """;

    /** What the user gets when the model cannot be reached at all. */
    private static final String UNREACHABLE = """
            I can't reach my language model right now, so I can't answer \
            that yet. My checks and alerts keep running, and I'll answer once \
            it's back.""";

    /** What the user gets when the model answers with nothing. */
    private static final String EMPTY_ANSWER = """
            My language model came back empty that time. Ask me again and \
            I'll have another go.""";

    private static final Set<String> DEPTH_WORDS =
            Set.of("why", "more", "detail", "details", "explain", "expand");

    /** A depth word only opens up the last answer inside a short message. */
    private static final int DEPTH_PHRASE_WORDS = 4;

    private static final Logger log = LoggerFactory.getLogger(AskService.class);

    private final ModelChain chain;
    private final List<ToolCallback> toolCallbacks;
    private final ToolLeagueNeed leagueNeed;
    private final ToolCallingManager toolCalling;
    private final ConversationStore conversation;
    private final RosterMoveAnswers rosterMoves;
    private final SavedChats savedChats;
    private final Clock clock;

    public AskService(ModelChain chain, LineupTools lineupTools, PlayerTools playerTools,
            TradeTools tradeTools, DraftTools draftTools, ContractTools contractTools,
            TeamTools teamTools, SettingsTools settingsTools, ToolCallingManager toolCalling,
            ConversationStore conversation, RosterMoveAnswers rosterMoves, SavedChats savedChats,
            Clock clock) {
        this.chain = chain;
        Object[] tools = {lineupTools, playerTools, tradeTools, draftTools, contractTools,
                teamTools, settingsTools};
        this.toolCallbacks = List.of(ToolCallbacks.from(tools));
        this.leagueNeed = ToolLeagueNeed.of(Stream.of(tools)
                .map(ClassUtils::getUserClass)
                .toArray(Class<?>[]::new));
        this.toolCalling = toolCalling;
        this.conversation = conversation;
        this.rosterMoves = rosterMoves;
        this.savedChats = savedChats;
        this.clock = clock;
    }

    /** What one Ask came to. */
    public sealed interface Reply {

        /**
         * A reply to send.
         *
         * @param fromModel false when no model answered and the text
         *        says so
         */
        record Answered(String text, About about, boolean fromModel) implements Reply {
        }

        /** The answer depends on a league and none is chosen, so nothing was answered. */
        record LeagueNeeded() implements Reply {
        }
    }

    /** What a reply is about, which decides whether it names a league. */
    public enum About {
        /** The answer depends on the league in scope. */
        LEAGUE,
        /** The answer is the same in every league. */
        EVERY_LEAGUE,
        /** The reply owns up to a failure and answers nothing. */
        NOTHING
    }

    /** Whether the league is settled before the loop runs, and how. */
    private sealed interface Mode {

        /** A league is in scope, settled the way {@code pick} says. */
        record LeagueInScope(LeaguePick pick) implements Mode {
        }

        /** No league is chosen, so the loop stops at a tool that needs one. */
        record NoLeague() implements Mode {
        }

        default List<ConversationStore.Turn> window(ConversationStore conversation,
                Instant now) {
            return this instanceof NoLeague ? conversation.windowForEveryLeague(now)
                    : conversation.window(now);
        }

        default boolean stopsAt(boolean needsLeague) {
            return this instanceof NoLeague && needsLeague;
        }

        /** The chat tools' context for one round of tool calls. */
        default Map<String, Object> toolContext(CheckedAnswers round) {
            Map<String, Object> context = new HashMap<>(round.toolContext());
            if (this instanceof LeagueInScope(LeaguePick pick)) {
                context.putAll(pick.toolContext());
            }
            return context;
        }
    }

    /** Which chat tools one run of the loop called. */
    private enum ToolUse {
        NONE, SAME_IN_EVERY_LEAGUE, LEAGUE;

        ToolUse and(boolean needsLeague) {
            return needsLeague || this == LEAGUE ? LEAGUE : SAME_IN_EVERY_LEAGUE;
        }
    }

    /** What the model and its tools came to in one run of the loop. */
    private sealed interface Loop {

        /**
         * @param text the reply, never blank
         * @param fromTool whether a tool's checked answer is the reply
         */
        record Said(String text, ToolUse tools, boolean fromTool) implements Loop {
        }

        record LeagueNeeded() implements Loop {
        }
    }

    /**
     * Answers one Ask for the league in scope and records the exchange
     * in the rolling window. A failure reply is not an answer, so it is
     * never recorded: a spell of them would otherwise evict the real
     * conversation and come back to the model as its own prior words.
     *
     * <p>Side effects: model calls, whatever the tools it calls do, one
     * write of the conversation, and what {@link SavedChats#save} keeps.
     *
     * @param pick how the league in scope was picked, which the chat
     *        tools read from their context
     * @return the reply to send back to the chat
     */
    public Reply.Answered answer(String question, LeaguePick pick) {
        if (ask(question, new Mode.LeagueInScope(pick)) instanceof Reply.Answered answered) {
            return answered;
        }
        throw new IllegalStateException("The Ask loop asked for a league while one was in scope.");
    }

    /**
     * Answers one Ask while several leagues are followed and none is
     * chosen. A question whose answer is the same in every league is
     * answered and recorded as {@link #answer} does. A question that
     * depends on a league is left unanswered: the loop stops at the
     * model's first call to a tool that needs a league, before any tool
     * of that round runs, and nothing is recorded.
     *
     * <p>Side effects: model calls, whatever the league-neutral tools it
     * calls do, and one write of the conversation when it answers.
     */
    public Reply answerBeforeLeague(String question) {
        return ask(question, new Mode.NoLeague());
    }

    /**
     * The two failures are told apart on purpose: a model that never
     * answered is a different thing from one that answered with
     * nothing, and claiming the wrong one would be a lie about what
     * the assistant can see.
     */
    private Reply ask(String question, Mode mode) {
        Instant now = clock.instant();
        List<ConversationStore.Turn> window = mode.window(conversation, now);
        List<Message> messages = prompt(question, window, mode, now);
        PromptId prompt = new PromptId(promptName(question, mode),
                Sha256.hex(messages.getFirst().getText()).substring(0, 12));
        Transcript transcript = new Transcript();
        BiConsumer<String, Boolean> save = (reply, fromTool) -> savedChats.save(
                new ChatText(Trace.current().id(), now, LeagueScope.bound().orElse(null), prompt,
                        transcript.said(), reply, fromTool), Trace.current());
        ModelChain.Result<Loop> result = chain.call(ModelChain.CallSite.ASK,
                turn -> converse(turn, prompt, messages, mode, transcript));
        return switch (result) {
            case ModelChain.Result.Exhausted<Loop> exhausted -> {
                save.accept(null, false);
                log.warn("Ask loop failed: {}", exhausted.reason());
                yield new Reply.Answered(exhausted.anyReached() ? EMPTY_ANSWER : UNREACHABLE,
                        About.NOTHING, false);
            }
            case ModelChain.Result.Answered<Loop>(_, Loop.LeagueNeeded _, _) ->
                    new Reply.LeagueNeeded();
            case ModelChain.Result.Answered<Loop>(_, Loop.Said said, _) -> {
                save.accept(said.text(), said.fromTool());
                About about = mode instanceof Mode.LeagueInScope ? about(said.tools(), window)
                        : About.EVERY_LEAGUE;
                if (about == About.LEAGUE) {
                    conversation.record(now, question, said.text());
                } else {
                    conversation.recordForEveryLeague(now, question, said.text());
                }
                yield new Reply.Answered(said.text(), about, true);
            }
        };
    }

    /**
     * A reply that called no tool carries on from the exchange before
     * it, so it is about the league unless that exchange was about every
     * league.
     */
    private static About about(ToolUse tools, List<ConversationStore.Turn> window) {
        return switch (tools) {
            case LEAGUE -> About.LEAGUE;
            case SAME_IN_EVERY_LEAGUE -> About.EVERY_LEAGUE;
            case NONE -> window.isEmpty() || !window.getLast().aboutEveryLeague()
                    ? About.LEAGUE : About.EVERY_LEAGUE;
        };
    }

    /**
     * Spring AI's tool-calling advisor can return a tool's result without
     * a second model reply only for a tool marked {@code returnDirect},
     * a fixed setting that applies to every round. Whether a checked
     * answer goes out as it is depends on what else the model called, so
     * the loop runs here.
     */
    private Loop converse(ModelChain.Turn turn, PromptId prompt, List<Message> start, Mode mode,
            Transcript transcript) throws ModelChain.UnusableReply {
        ChatClient chat = turn.provider().chat();
        List<Message> history = start;
        ToolUse tools = ToolUse.NONE;
        while (true) {
            List<Message> sent = history;
            transcript.sent(sent);
            OpenCall call = turn.ask(prompt, null, 1, () -> chat.prompt()
                    .messages(sent)
                    .tools(toolCallbacks)
                    .advisors(AdvisorParams.toolCallingAdvisorAutoRegister(false))
                    .call()
                    .chatResponse());
            ChatResponse response = call.response();
            if (response == null || !response.hasToolCalls()) {
                String text = call.text();
                if (text == null || text.isBlank()) {
                    call.unusable(NoAnswer.EMPTY);
                    throw new ModelChain.UnusableReply("The model answered with no content.");
                }
                call.answered();
                return new Loop.Said(text, tools, false);
            }
            List<AssistantMessage.ToolCall> calls = toolCalls(response);
            boolean needsLeague = calls.stream()
                    .anyMatch(asked -> leagueNeed.needsLeague(asked.name(), asked.arguments()));
            if (mode.stopsAt(needsLeague)) {
                call.calledTools(CallEnding.CALLED_TOOLS, List.of());
                return new Loop.LeagueNeeded();
            }
            CheckedAnswers round = CheckedAnswers.forRound(
                    tools == ToolUse.NONE && calls.size() == 1);
            tools = tools.and(needsLeague);
            ToolRuns runs = new ToolRuns();
            Prompt withTools = new Prompt(history, ToolCallingChatOptions.builder()
                    .toolCallbacks(runs.timing(toolCallbacks))
                    .toolContext(mode.toolContext(round))
                    .build());
            CallEnding ending = CallEnding.CALLED_TOOLS;
            try {
                ToolExecutionResult executed =
                        turn.timed(() -> toolCalling.executeToolCalls(withTools, response));
                history = executed.conversationHistory();
                transcript.sent(history);
                Optional<String> checked = round.answerToSendAsIs();
                if (checked.isPresent()) {
                    ending = CallEnding.ANSWERED_BY_TOOL;
                    return new Loop.Said(checked.get(), tools, true);
                }
            } finally {
                call.calledTools(ending, runs.ended());
            }
        }
    }

    private static List<AssistantMessage.ToolCall> toolCalls(ChatResponse response) {
        return response.getResults().stream()
                .flatMap(generation -> generation.getOutput().getToolCalls().stream())
                .toList();
    }

    /** Each way the instructions are put together is a prompt of its own, to compare over time. */
    private static String promptName(String question, Mode mode) {
        return "chat" + (wantsDepth(question) ? "-deep" : "-brief")
                + (mode instanceof Mode.NoLeague ? "-no-league" : "");
    }

    /**
     * Returns the instructions a question is answered under.
     *
     * @param leagueChosen whether the league it is about is settled
     *        before the model is asked
     */
    public static String instructions(String question, boolean leagueChosen) {
        return SYSTEM + (wantsDepth(question) ? DEEP : BRIEF)
                + (leagueChosen ? "" : NO_LEAGUE_CHOSEN);
    }

    private List<Message> prompt(String question, List<ConversationStore.Turn> window,
            Mode mode, Instant now) {
        List<Message> messages = new ArrayList<>();
        messages.add(new SystemMessage(instructions(question, mode instanceof Mode.LeagueInScope)));
        List<RosterMoveAnswers.Message> sent = mode instanceof Mode.LeagueInScope
                ? rosterMoves.recent(now) : List.of();
        int next = 0;
        for (ConversationStore.Turn turn : window) {
            while (next < sent.size() && !sent.get(next).at().isAfter(turn.at())) {
                messages.add(new AssistantMessage(sent.get(next++).text()));
            }
            messages.add(switch (turn.role()) {
                case USER -> new UserMessage(turn.text());
                case ASSISTANT -> new AssistantMessage(turn.text());
            });
        }
        sent.stream().skip(next)
                .forEach(message -> messages.add(new AssistantMessage(message.text())));
        messages.add(new UserMessage(question));
        return messages;
    }

    /**
     * True when the message is the user opening up the last answer:
     * "why", "more", "tell me more". A question that starts with "why"
     * counts however long it runs; otherwise only a short message does,
     * so "I want more points from my flex" stays a fresh question.
     */
    private static boolean wantsDepth(String question) {
        String normalized = question.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z ]", " ")
                .replaceAll(" +", " ")
                .trim();
        if (normalized.equals("why") || normalized.startsWith("why ")) {
            return true;
        }
        List<String> words = List.of(normalized.split(" "));
        return words.size() <= DEPTH_PHRASE_WORDS
                && words.stream().anyMatch(DEPTH_WORDS::contains);
    }
}
