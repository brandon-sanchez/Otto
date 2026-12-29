package otto.advice;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Component;

import otto.model.ChatProvider;
import otto.model.ModelChain;
import otto.model.OpenCall;
import otto.records.DecisionRecord;
import otto.records.ModelExchange;
import otto.storage.OttoJson;
import otto.traces.CallEnding;
import otto.traces.NoAnswer;
import otto.traces.PromptId;

/**
 * Gets advice the model writes from an evidence bundle, checked before
 * anyone sees it. The model forms the opinion and writes the message;
 * its {@link AdviceForm}, built on {@link AdviceCheck}, holds it to the
 * evidence. An answer that fails gets exactly one correction attempt,
 * which is handed the specific failures; if that fails too, the advice
 * is rejected, never patched up by code.
 *
 * <p>Each call to {@code write} makes one or two model calls with no
 * tools to each provider the {@link ModelChain} tries, and tries the
 * next provider only when the one before it failed.
 */
@Component
public class AdviceWriter implements RecordedForms {

    private static final String GROUNDING = FriendVoice.PERSONA + """
            You are writing to the user about their lineup and roster.

            The user message is an evidence bundle as JSON. State facts only from the
            evidence bundle: never from memory, never invented. Every number you write
            must appear in the evidence. Name only players listed in "players".
            """ + RankConvention.ADVICE_RULES + """

            Decide what the user should do. Choose one of "legalMoves", or no change
            when "noChangeAllowed" is true.
            """ + AdvicePrompt.DECIDING_FACTS + """
            Put the recommendation on the first line,
            in bold, such as <b>Start one player over another</b>. Leave a blank
            line, then give the main reason in one short line and at most one more short
            line for what is uncertain or what would change the call.

            """;

    private static final String PLAYER_DECISION = """
            Also decide what to do with the player the decision is about: choose
            exactly one of "rosterPlans" by its "id", lead with it in bold, written in
            plain words and never as its id, and explain
            it in two or three short lines that connect his news, the league's format
            and rules, and the roster. Focus on what the news changes for the user's
            roster or lineup. Mention the status again only when the label itself matters,
            such as when a team says he is Out but Sleeper still shows Questionable. Name every
            player the plan drops or adds. Name another player only when the advice
            recommends a lineup move or roster plan that involves him, and never compare
            the player with anyone the advice leaves where he is. Weigh the
            league's format: redraft is about this season, dynasty and keeper leagues
            also value the seasons after it. A missing projection or report is
            unknown, never zero. When "unknowns" lists evidence ids, the decision
            depends on facts no source supplied: make the advice conditional, say what
            is missing and what would change your call, and list each id in
            "conditions".

            """;

    private static final String VOICE = FriendVoice.RULE + """

            Introduce every player by full name before using a surname alone. When
            "kickoffPhrase" is present, use it word for word. Never say a player or a
            game "locks". Never write a confidence label such as High or Medium; when
            something is uncertain, say exactly what is uncertain. Stay under
            "maxLength" characters. Never state a dollar amount unless "budget" is set.

            """;

    private static final String ANSWER_FIELDS = String.join(",\n",
            "  \"message\": \"the text the user receives\"",
            "  \"move\": {\"start\": \"<playerId>\", \"bench\": \"<playerId or null>\", "
                    + "\"slot\": \"<slot, copied exactly from legalMoves>\"}",
            "  \"players\": [\"<playerId of every player the message names>\"]",
            "  \"claims\": [{\"text\": \"<one factual statement>\", "
                    + "\"evidence\": [\"<evidence id>\"]}]",
            "  \"comparisons\": [{\"higher\": \"<playerId>\", \"lower\": \"<playerId>\", "
                    + "\"basis\": \"projection\"}]");

    private static final String LINEUP_SHAPE = "Answer with only this JSON object:\n{\n"
            + ANSWER_FIELDS + "\n}\nUse null for \"move\" to recommend no change.\n"
            + Citations.RULE;

    private static final String DECISION_SHAPE = "Answer with only this JSON object:\n{\n"
            + ANSWER_FIELDS + ",\n"
            + "  \"plan\": \"<id of the chosen roster plan>\",\n"
            + "  \"conditions\": [\"<id of each unknown the advice is conditional on>\"]\n"
            + "}\nUse null for \"move\" to recommend no lineup change.\n" + Citations.RULE;

    /** One answer, then one correction carrying its failures. */
    private static final int ATTEMPTS = 2;

    private static final Logger log = LoggerFactory.getLogger(AdviceWriter.class);

    private final ModelChain chain;
    private final AdviceForm<AdviceAnswer> lineup;
    private final AdviceForm<AdviceAnswer> playerDecision;

    /** Asks models through {@code chain} and checks answers with {@code check}. */
    public AdviceWriter(ModelChain chain, AdviceCheck check) {
        this.chain = chain;
        this.lineup = AdviceForm.of("lineup-advice", GROUNDING + VOICE + LINEUP_SHAPE, check::check);
        this.playerDecision = AdviceForm.of("player-decision",
                GROUNDING + PLAYER_DECISION + VOICE + DECISION_SHAPE, check::check);
    }

    @Override
    public Optional<AdviceForm<?>> formFor(DecisionRecord record) {
        return switch (record.kind()) {
            case ALERT -> Optional.of(lineup);
            case PLAYER_DECISION -> Optional.of(playerDecision);
            default -> Optional.empty();
        };
    }

    /**
     * The form for bench-edge, lineup-legality and pregame advice: one
     * lineup move, or none.
     */
    public AdviceForm<AdviceAnswer> lineup() {
        return lineup;
    }

    /**
     * The form for a status change on one of the user's players: a
     * lineup move plus one of the bundle's roster plans, conditional on
     * every unknown the bundle lists.
     */
    public AdviceForm<AdviceAnswer> playerDecision() {
        return playerDecision;
    }

    /**
     * Asks for advice of one form, checks it, and corrects it once when
     * it fails. A provider that cannot be reached, or whose reply cannot
     * be read, is skipped, and the next provider in the chain gets the
     * same bundle and instructions. The correction stays with the
     * provider that wrote the failed answer. The last provider the chain
     * can ask gets a correction for an unreadable reply too, since no
     * one is left to skip to.
     *
     * @param runId the run the exchanges will be recorded under, which
     *        links each call's trace to its Decision Record
     */
    public <T> AdviceResult<T> write(EvidenceBundle bundle, AdviceForm<T> form, String runId) {
        List<ModelExchange> exchanges = new ArrayList<>();
        ModelChain.ProviderCall<AdviceResult<T>> turns = new ModelChain.ProviderCall<>() {
            @Override
            public AdviceResult<T> call(ModelChain.Turn turn) throws ModelChain.UnusableReply {
                return converse(turn, bundle, form, runId, exchanges);
            }

            @Override
            public void passedOver(ChatProvider provider, String reason) {
                exchanges.add(new ModelExchange(1, request(form, opening(bundle)),
                        NullNode.getInstance(), List.of(reason), provider.name(),
                        provider.model()));
            }
        };
        return switch (chain.call(ModelChain.CallSite.ADVICE, turns)) {
            case ModelChain.Result.Answered<AdviceResult<T>> answered -> answered.value();
            case ModelChain.Result.Exhausted<AdviceResult<T>> exhausted ->
                    new AdviceResult.Unavailable<>(exhausted.reason(), exchanges);
        };
    }

    /**
     * One provider's turn: the first answer and, when it fails its
     * checks, the one correction.
     */
    private <T> AdviceResult<T> converse(ModelChain.Turn turn, EvidenceBundle bundle,
            AdviceForm<T> form, String runId, List<ModelExchange> exchanges) throws ModelChain.UnusableReply {
        ChatProvider provider = turn.provider();
        List<Message> conversation = opening(bundle);
        PromptId prompt = new PromptId(form.name(), form.promptVersion());
        List<String> failures = List.of();
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            JsonNode request = request(form, conversation);
            OpenCall call;
            try {
                call = turn.ask(prompt, runId, attempt, () -> provider.chat().prompt()
                        .system(form.instructions()).messages(conversation).call()
                        .chatResponse());
            } catch (RuntimeException e) {
                exchanges.add(exchange(provider, attempt, request, NullNode.getInstance(),
                        List.of(ModelChain.unreachable(e))));
                throw e;
            }
            String reply = call.text();
            if (reply == null || reply.isBlank()) {
                call.unusable(NoAnswer.EMPTY);
                String reason = "The model answered with nothing.";
                exchanges.add(exchange(provider, attempt, request, TextNode.valueOf(""),
                        List.of(reason)));
                throw new ModelChain.UnusableReply(reason);
            }
            AdviceCheck.Verdict<T> verdict = form.check(bundle, reply);
            exchanges.add(exchange(provider, attempt, request, response(reply),
                    verdict.messages()));
            List<String> brokenRules = verdict.failures().stream()
                    .map(failure -> failure.rule().code())
                    .distinct()
                    .toList();
            if (verdict instanceof AdviceCheck.Verdict.Passed<T> passed) {
                call.judged(CallEnding.PASSED, brokenRules);
                return new AdviceResult.Approved<>(passed.answer(), exchanges);
            }
            failures = verdict.messages();
            if (verdict instanceof AdviceCheck.Verdict.Failed<T> failed
                    && failed.answer().isEmpty() && turn.laterProviderRemains()) {
                call.unreadable(brokenRules);
                throw new ModelChain.UnusableReply(String.join(" ", failures));
            }
            call.judged(attempt < ATTEMPTS ? CallEnding.SENT_BACK : CallEnding.REJECTED,
                    brokenRules);
            log.info("Advice attempt {} from {} failed its checks: {}", attempt,
                    provider.name(), failures);
            conversation.add(new AssistantMessage(reply));
            conversation.add(new UserMessage(correction(failures)));
        }
        return new AdviceResult.Rejected<>(failures, exchanges);
    }

    private static List<Message> opening(EvidenceBundle bundle) {
        List<Message> conversation = new ArrayList<>();
        conversation.add(new UserMessage(json(bundle)));
        return conversation;
    }

    private static ModelExchange exchange(ChatProvider provider, int attempt, JsonNode request,
            JsonNode response, List<String> failures) {
        return new ModelExchange(attempt, request, response, failures, provider.name(),
                provider.model());
    }

    private static String correction(List<String> failures) {
        StringBuilder text = new StringBuilder("Your answer failed these checks:");
        failures.forEach(failure -> text.append("\n- ").append(failure));
        return text.append("\nReturn the corrected JSON answer.").toString();
    }

    private static JsonNode request(AdviceForm<?> form, List<Message> conversation) {
        ObjectNode request = OttoJson.MAPPER.createObjectNode();
        request.put("promptVersion", form.promptVersion());
        ArrayNode messages = request.putArray("messages");
        messages.addObject().put("role", "system").put("content", form.instructions());
        conversation.forEach(message -> messages.addObject()
                .put("role", message instanceof AssistantMessage ? "assistant" : "user")
                .put("content", message.getText()));
        return request;
    }

    private static JsonNode response(String reply) {
        try {
            return OttoJson.MAPPER.readTree(reply);
        } catch (IOException e) {
            return TextNode.valueOf(reply);
        }
    }

    private static String json(EvidenceBundle bundle) {
        try {
            return OttoJson.MAPPER.writeValueAsString(bundle);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot write an evidence bundle", e);
        }
    }
}
