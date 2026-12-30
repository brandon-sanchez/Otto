package otto.harness;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import otto.directory.DirectoryPlayer;
import otto.directory.PlayerDirectory;
import otto.directory.PlayerDirectoryStore;
import otto.storage.DocumentBackend;
import otto.storage.JsonStore;

/**
 * A Player Directory held in memory, for tests that check advice
 * without a stored players file.
 */
public final class FakePlayerDirectory {

    private static final DocumentBackend NOTHING_STORED = new DocumentBackend() {
        @Override
        public Optional<byte[]> load(String name) {
            return Optional.empty();
        }

        @Override
        public void store(String name, byte[] json) {
        }

        @Override
        public void delete(String name) {
        }
    };

    private FakePlayerDirectory() {
    }

    /** Returns a directory store that has never stored a directory. */
    public static PlayerDirectoryStore empty() {
        return new PlayerDirectoryStore(new JsonStore(NOTHING_STORED));
    }

    /**
     * Returns a directory store that always reads these players.
     *
     * @param players the directory's players, by Sleeper id
     */
    public static PlayerDirectoryStore of(Map<String, DirectoryPlayer> players) {
        PlayerDirectory directory = new PlayerDirectory("etag", Instant.EPOCH, players, Map.of(),
                Map.of());
        return new PlayerDirectoryStore(new JsonStore(NOTHING_STORED)) {
            @Override
            public Optional<PlayerDirectory> read() {
                return Optional.of(directory);
            }
        };
    }
}
