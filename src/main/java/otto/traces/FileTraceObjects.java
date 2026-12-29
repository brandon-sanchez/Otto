package otto.traces;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import otto.OttoProperties;

/**
 * The laptop's traces: one file per key under
 * {@code <storageDir>/traces}. Each write deletes every day
 * that is past its kind's time, as the bucket's lifecycle rules do in
 * the deployed assistant.
 */
@Component
@Profile("!aws")
public class FileTraceObjects implements TraceObjects {

    private static final Logger log = LoggerFactory.getLogger(FileTraceObjects.class);

    private final Path dir;

    @Autowired
    public FileTraceObjects(OttoProperties properties) {
        this(Path.of(properties.storageDir(), "traces"));
    }

    public FileTraceObjects(Path dir) {
        this.dir = dir.toAbsolutePath().normalize();
    }

    @Override
    public void put(String key, byte[] bytes) {
        Path file = dir.resolve(key);
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write trace object " + key, e);
        }
        deleteExpiredDays(LocalDate.parse(file.getParent().getFileName().toString()));
    }

    /** A day that cannot be deleted now is left for the next write. */
    private void deleteExpiredDays(LocalDate today) {
        for (TraceKind kind : TraceKind.values()) {
            LocalDate oldest = today.minusDays(kind.keptFor().toDays());
            try (Stream<Path> days = Files.find(dir.resolve(kind.root()), 2,
                    (path, _) -> isDayBefore(oldest, path.getFileName().toString()))) {
                for (Path day : days.toList()) {
                    deleteDay(day);
                }
            } catch (NoSuchFileException e) {
                log.debug("No traces of kind {} to expire", kind);
            } catch (IOException | UncheckedIOException e) {
                log.warn("Could not delete expired traces of kind {}", kind, e);
            }
        }
    }

    private static boolean isDayBefore(LocalDate oldest, String name) {
        try {
            return LocalDate.parse(name).isBefore(oldest);
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    private static void deleteDay(Path day) throws IOException {
        try (Stream<Path> files = Files.list(day)) {
            for (Path file : files.toList()) {
                Files.deleteIfExists(file);
            }
        }
        Files.deleteIfExists(day);
    }

    @Override
    public void deleteAll(String prefix) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            List<Path> matching = files
                    .filter(Files::isRegularFile)
                    .filter(file -> keyOf(file).startsWith(prefix))
                    .toList();
            for (Path file : matching) {
                Files.delete(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot delete traces under " + prefix, e);
        }
    }

    private String keyOf(Path file) {
        return dir.relativize(file).toString().replace(file.getFileSystem().getSeparator(), "/");
    }
}
