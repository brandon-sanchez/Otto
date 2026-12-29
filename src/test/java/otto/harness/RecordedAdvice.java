package otto.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import otto.advice.AdviceForm;
import otto.advice.EvidenceBundle;
import otto.advice.RecordedForms;
import otto.records.DecisionRecord;
import otto.records.ModelExchange;
import otto.storage.OttoJson;

/**
 * The advice a Decision Record holds, ready to be asked for or checked
 * again.
 *
 * @param instructions the instructions it was written under
 * @param bundle the evidence it was written from
 * @param form today's form for it
 */
public record RecordedAdvice(DecisionRecord record, String instructions, EvidenceBundle bundle,
        AdviceForm<?> form) {

    /**
     * Returns the record's advice, or empty when no model was asked for
     * it or none of the writers can rebuild its form.
     */
    public static Optional<RecordedAdvice> of(DecisionRecord record,
            List<RecordedForms> writers) {
        if (record.exchanges().isEmpty()) {
            return Optional.empty();
        }
        JsonNode messages = record.exchanges().getFirst().request().path("messages");
        return writers.stream()
                .flatMap(writer -> writer.formFor(record).stream())
                .findFirst()
                .map(form -> new RecordedAdvice(record, messages.path(0).path("content").asText(),
                        bundle(messages.path(1).path("content").asText()), form));
    }

    /** Returns every record under a folder, however deep. */
    public static List<DecisionRecord> recordsUnder(Path dir) {
        if (!Files.exists(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(file -> file.toString().endsWith(".json")).sorted()
                    .map(RecordedAdvice::record).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Returns the reply of one exchange as the model wrote it, or empty when none came. */
    public static Optional<String> reply(ModelExchange exchange) {
        JsonNode response = exchange.response();
        return Optional.of(response.isTextual() ? response.asText() : response.toString())
                .filter(reply -> !response.isNull() && !reply.isBlank());
    }

    private static DecisionRecord record(Path file) {
        try {
            return OttoJson.MAPPER.readValue(file.toFile(), DecisionRecord.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static EvidenceBundle bundle(String json) {
        try {
            return OttoJson.MAPPER.readValue(json, EvidenceBundle.class);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }
}
