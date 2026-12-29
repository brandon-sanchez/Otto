package otto.traces;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import otto.OttoProperties;

/**
 * The laptop's traces: one file per key under
 * {@code <storageDir>/traces}. Nothing expires them here.
 */
@Component
@Profile("!aws")
public class FileTraceObjects implements TraceObjects {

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
