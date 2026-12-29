package otto.traces;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileTraceObjectsTest {

    @TempDir
    private Path dir;

    @Test
    void deletingOneUserLeavesAnotherWhoseIdStartsTheSameWay() {
        FileTraceObjects objects = new FileTraceObjects(dir);
        objects.put("calls/user=777/2026-10-10/a-1.json", new byte[] {1});
        objects.put("calls/user=7771/2026-10-10/b-1.json", new byte[] {2});

        new TracesPurge(objects).deleteUser("777");

        assertThat(dir.resolve("calls/user=777/2026-10-10/a-1.json")).doesNotExist();
        assertThat(dir.resolve("calls/user=7771/2026-10-10/b-1.json")).exists();
    }

    @Test
    void aUserIdThatCouldReshapeAKeyDeletesNothing() {
        FileTraceObjects objects = new FileTraceObjects(dir);
        objects.put("calls/user=777/a-1.json", new byte[] {1});

        assertThatThrownBy(() -> new TracesPurge(objects).deleteUser("777/.."))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(dir.resolve("calls/user=777/a-1.json")).exists();
    }

    @Test
    void deletingBeforeAnythingIsTracedDoesNothing() {
        assertThatCode(() -> new TracesPurge(new FileTraceObjects(dir.resolve("none")))
                .deleteUser("777")).doesNotThrowAnyException();
        assertThat(Files.exists(dir.resolve("none"))).isFalse();
    }
}
