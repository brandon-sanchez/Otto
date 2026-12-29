package otto.alerts;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import otto.advice.FriendVoice;
import otto.advice.Sha256;
import otto.format.TelegramHtml;
import otto.delivery.DeliveryBasis;
import otto.model.ModelChain;
import otto.model.OpenCall;
import otto.research.PreSendResearch;
import otto.storage.OttoJson;
import otto.traces.NoAnswer;
import otto.traces.PromptId;

/**
 * Words a Recommendation as the outbound Alert text: one single-shot
 * LLM call with no tools, through the {@link ModelChain}. The pipeline
 * hands the model computed JSON facts; the model phrases them and never
 * alters them. On any failure a deterministic fallback text carries the
 * same facts, so an Alert always goes out.
 */
@Component
public class AlertPhraser {

    private static final String SYSTEM = FriendVoice.PERSONA + """
            Phrase the computed recommendation below as a short Telegram alert. Code
            may put a headline above your text, so never write a headline yourself.
            Your first line is the action, in bold. Leave a blank line before the reason.
            Give the reason in one short line from the pros, and when something is uncertain,
            leave a blank line and add one more short line saying exactly what, from the
            cons. Never write a confidence label.
            Introduce players by full name. Use only the facts given. Never invent numbers,
            names, or reasons. When the event includes latestReport, it is the
            newest injury, availability or roster report, read just now: mention
            it and credit latestReportSource.

            Spend the explanation on what changed for the user's roster. Avoid repeating
            the status if the reason is clear without it. Never use bullets, Markdown or a
            table.

            """ + FriendVoice.RULE;

    private static final PromptId PROMPT = new PromptId("alert-wording",
            Sha256.hex(SYSTEM).substring(0, 12));

    private static final Logger log = LoggerFactory.getLogger(AlertPhraser.class);

    private final ModelChain chain;

    public AlertPhraser(ModelChain chain) {
        this.chain = chain;
    }

    /**
     * Returns the Alert text for a Recommendation, phrased by the first
     * provider in the model chain that answers, or the deterministic
     * fallback text when none does.
     */
    public String phrase(Map<String, String> eventFacts, Recommendation recommendation) {
        String facts;
        try {
            facts = OttoJson.MAPPER.writeValueAsString(Map.of(
                    "event", eventFacts,
                    "recommendation", recommendation));
        } catch (JsonProcessingException e) {
            log.warn("Cannot write Alert facts, using deterministic fallback", e);
            return asProse(recommendation);
        }
        return switch (chain.call(ModelChain.CallSite.PHRASING, turn -> {
            OpenCall call = turn.ask(PROMPT, null, 1, () -> turn.provider().chat().prompt()
                    .system(SYSTEM).user(facts).call().chatResponse());
            String content = call.text();
            if (content == null || content.isBlank()) {
                call.unusable(NoAnswer.EMPTY);
                throw new ModelChain.UnusableReply("The model answered with nothing.");
            }
            call.answered();
            return content;
        })) {
            case ModelChain.Result.Answered<String> answered -> answered.value();
            case ModelChain.Result.Exhausted<String> exhausted -> {
                log.warn("LLM phrasing failed, using deterministic fallback: {}",
                        exhausted.reason());
                yield asProse(recommendation);
            }
        };
    }

    /**
     * Returns a fingerprint of what {@link #phrase} would be asked to
     * word. Two inputs with the same fingerprint say the same thing, so
     * text phrased from one stands for the other. The facts in
     * {@link PreSendResearch#READ_STATUS_FACTS} are left out, because
     * they describe the news read rather than anything the Alert says.
     */
    public DeliveryBasis basis(Map<String, String> eventFacts, Recommendation recommendation) {
        Map<String, String> said = new TreeMap<>(eventFacts);
        said.keySet().removeAll(PreSendResearch.READ_STATUS_FACTS);
        try {
            return DeliveryBasis.of(Sha256.hex(OttoJson.MAPPER.writeValueAsString(said)
                    + OttoJson.MAPPER.writeValueAsString(recommendation)));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot fingerprint Alert facts", e);
        }
    }

    /**
     * The fallback text: the action in bold, then the pros and cons.
     */
    private static String asProse(Recommendation recommendation) {
        String action = sentence(recommendation.action());
        String reason = Stream.of(paragraph(recommendation.pros()), paragraph(recommendation.cons()))
                .filter(line -> !line.isEmpty())
                .collect(Collectors.joining("\n"));
        return Stream.of(action.isEmpty() ? "" : TelegramHtml.bold(action), reason)
                .filter(section -> !section.isEmpty())
                .collect(Collectors.joining("\n\n"));
    }

    private static String paragraph(List<String> items) {
        return items.stream().map(AlertPhraser::sentence).collect(Collectors.joining(" "));
    }

    private static String sentence(String text) {
        String stripped = text.strip();
        return stripped.isEmpty() || stripped.matches(".*[.!?]$") ? stripped : stripped + ".";
    }
}
