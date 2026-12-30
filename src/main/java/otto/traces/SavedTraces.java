package otto.traces;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import otto.storage.OttoJson;

/**
 * Traces read back from a folder, for the commands that study them.
 *
 * @param unreadable the files left out because they hold no trace
 */
public record SavedTraces(List<ModelCall> calls, List<ChatText> chatTexts,
        List<Unhelpful> unhelpful, List<Path> unreadable) {

    /**
     * Reads every trace under a folder laid out as the traces bucket is:
     * a copy of the bucket, or {@code <storageDir>/traces}.
     *
     * @throws IOException when the folder is missing or cannot be read
     */
    public static SavedTraces in(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            throw new IOException("No folder of traces at " + dir);
        }
        List<Path> unreadable = new ArrayList<>();
        return new SavedTraces(read(dir, TraceKind.CALL, ModelCall.class, unreadable),
                read(dir, TraceKind.CHAT_TEXT, ChatText.class, unreadable),
                read(dir, TraceKind.UNHELPFUL, Unhelpful.class, unreadable), unreadable);
    }

    private static <T> List<T> read(Path dir, TraceKind kind, Class<T> type,
            List<Path> unreadable) throws IOException {
        Path root = dir.resolve(kind.root());
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        List<Path> files;
        try (Stream<Path> found = Files.walk(root)) {
            files = found.filter(file -> file.toString().endsWith(".json")).sorted().toList();
        }
        List<T> values = new ArrayList<>();
        for (Path file : files) {
            try {
                values.add(OttoJson.MAPPER.readValue(file.toFile(), type));
            } catch (IOException e) {
                unreadable.add(file);
            }
        }
        return List.copyOf(values);
    }
}
