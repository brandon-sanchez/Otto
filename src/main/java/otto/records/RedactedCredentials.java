package otto.records;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import otto.storage.OttoJson;

/**
 * Every credential the app holds. Text that is stored for later reading
 * goes through {@link #redact} first.
 *
 * @param values the credentials, longest first so one that contains
 *        another is replaced whole; nulls, blanks and the "unset"
 *        placeholder are dropped on construction
 */
public record RedactedCredentials(List<String> values) {

    private static final String REDACTED = "[redacted]";

    /** The api-key default when no key is configured; not a credential. */
    private static final String UNSET = "unset";

    public RedactedCredentials {
        values = values.stream()
                .filter(Objects::nonNull)
                .filter(value -> !value.isBlank() && !value.equals(UNSET))
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
    }

    /** Returns the JSON with every credential inside a string value replaced by a marker. */
    public JsonNode redact(JsonNode node) {
        if (node.isTextual()) {
            return TextNode.valueOf(redact(node.textValue()));
        }
        if (node.isObject()) {
            ObjectNode copy = OttoJson.MAPPER.createObjectNode();
            node.properties().forEach(property ->
                    copy.set(property.getKey(), redact(property.getValue())));
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = OttoJson.MAPPER.createArrayNode();
            node.forEach(element -> copy.add(redact(element)));
            return copy;
        }
        return node;
    }

    private String redact(String text) {
        String redacted = text;
        for (String credential : values) {
            redacted = redacted.replace(credential, REDACTED);
        }
        return redacted;
    }
}
