package otto.directory;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The stored, trimmed subset of Sleeper's players file. Its players are
 * QB, RB, WR, and TE only, and all player lookups read from them.
 *
 * Defenders on an NFL team ride alongside in their own map, kept only
 * for the injury designation that says whether a defensive starter
 * plays. No lookup finds them and no roster check reads them.
 *
 * Kickers and fullbacks have a map of their own too, kept to name a
 * starter in a lineup already played. No lookup finds them either.
 *
 * @param players Sleeper id to offensive player
 * @param defenders Sleeper id to defender; empty when the stored copy
 *        carries none
 * @param specialists Sleeper id to kicker or fullback; empty when the
 *        stored copy carries none
 * @param everyoneKept true when this copy was trimmed from a players
 *        file with all three maps kept; false for a copy that never
 *        kept one of them, which must be downloaded in full once
 *        however its ETag reads
 */
public record PlayerDirectory(
        String etag,
        Instant checkedAt,
        Map<String, DirectoryPlayer> players,
        Map<String, DirectoryPlayer> defenders,
        Map<String, DirectoryPlayer> specialists,
        boolean everyoneKept) {

    /** The positions of the players the directory keeps, in the order a lineup lists them. */
    public static final List<String> POSITIONS = List.of("QB", "RB", "WR", "TE");

    public PlayerDirectory {
        defenders = defenders == null ? Map.of() : defenders;
        specialists = specialists == null ? Map.of() : specialists;
    }

    /** A copy trimmed from a players file with everyone kept. */
    public PlayerDirectory(String etag, Instant checkedAt, Map<String, DirectoryPlayer> players,
            Map<String, DirectoryPlayer> defenders, Map<String, DirectoryPlayer> specialists) {
        this(etag, checkedAt, players, defenders, specialists, true);
    }

    /**
     * Returns the ETag to revalidate this copy with; empty for a copy
     * that never kept someone, since Sleeper would answer 304 and the
     * copy would stay without him until the file itself changed.
     */
    public Optional<String> revalidationEtag() {
        return everyoneKept ? Optional.ofNullable(etag) : Optional.empty();
    }

    public PlayerDirectory withCheckedAt(Instant newCheckedAt) {
        return new PlayerDirectory(etag, newCheckedAt, players, defenders, specialists,
                everyoneKept);
    }
}
