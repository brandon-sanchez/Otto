package otto.draft;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import otto.sleeper.SleeperClient;
import otto.sleeper.SourceResult;
import otto.storage.JsonStore;

/**
 * Reads Sleeper's average draft positions from its undocumented season
 * projections, a file of about 3 MB that Otto trims to the positions alone.
 */
@Component
class DraftPositionFeed {

    private static final Logger log = LoggerFactory.getLogger(DraftPositionFeed.class);

    private static final String DOCUMENT = "draft-positions-";

    private static final Duration REFRESHED_AFTER = Duration.ofDays(1);
    private static final Duration RETRIED_AFTER = Duration.ofHours(1);

    private static final Duration STALE_AFTER = Duration.ofDays(14);

    /** Past the end of the longest draft. Sleeper writes 999 for a player nobody drafts. */
    private static final double LAST_POSITION = 400;

    private final SleeperClient sleeper;
    private final JsonStore store;

    DraftPositionFeed(SleeperClient sleeper, JsonStore store) {
        this.sleeper = sleeper;
        this.store = store;
    }

    /**
     * Returns where players have been going in drafts for the season.
     *
     * <p>Side effects: at most one Sleeper request a day while it answers and
     * one an hour while it doesn't, and the write that stores its answer.
     *
     * @return empty when Otto has no answer less than two weeks old
     */
    Optional<DraftPositions> read(String season, Instant now) {
        Optional<DraftPositions> stored = store.read(DOCUMENT + season, DraftPositions.class);
        Optional<DraftPositions> latest = stored.filter(kept -> !due(kept, now))
                .or(() -> Optional.of(refresh(season, stored, now)));
        return latest.filter(kept -> kept.readAt() != null
                && Duration.between(kept.readAt(), now).compareTo(STALE_AFTER) < 0);
    }

    private static boolean due(DraftPositions stored, Instant now) {
        boolean answered = stored.askedAt().equals(stored.readAt());
        return Duration.between(stored.askedAt(), now)
                .compareTo(answered ? REFRESHED_AFTER : RETRIED_AFTER) >= 0;
    }

    private DraftPositions refresh(String season, Optional<DraftPositions> stored, Instant now) {
        Map<String, Map<DraftPositions.League, Double>> positions = fetch(season);
        if (!positions.isEmpty()) {
            return write(new DraftPositions(season, now, now, positions));
        }
        Optional<DraftPositions> held = store.read(DOCUMENT + season, DraftPositions.class);
        boolean refreshedMeanwhile = held.isPresent() && !held.equals(stored)
                && !due(held.get(), now);
        return refreshedMeanwhile ? held.get() : write(new DraftPositions(season, now,
                held.map(DraftPositions::readAt).orElse(null),
                held.map(DraftPositions::byPlayer).orElse(Map.of())));
    }

    private DraftPositions write(DraftPositions positions) {
        store.write(DOCUMENT + positions.season(), positions);
        return positions;
    }

    private Map<String, Map<DraftPositions.League, Double>> fetch(String season) {
        return switch (sleeper.get("/projections/nfl/" + season + "?season_type=regular"
                + "&position[]=QB&position[]=RB&position[]=WR&position[]=TE", null)) {
            case SourceResult.Ok<SleeperClient.Fetched> ok -> trim(ok.value().body());
            case SourceResult.Unavailable<SleeperClient.Fetched> unavailable -> {
                log.warn("Sleeper's draft positions for {} did not arrive: {}", season,
                        unavailable.reason());
                yield Map.of();
            }
        };
    }

    private static Map<String, Map<DraftPositions.League, Double>> trim(JsonNode players) {
        Map<String, Map<DraftPositions.League, Double>> positions = new HashMap<>();
        for (JsonNode player : players) {
            Map<DraftPositions.League, Double> his = new EnumMap<>(DraftPositions.League.class);
            for (DraftPositions.League league : DraftPositions.League.values()) {
                JsonNode position = player.path("stats").path(league.stat());
                if (position.isNumber() && position.asDouble() > 0
                        && position.asDouble() < LAST_POSITION) {
                    his.put(league, position.asDouble());
                }
            }
            if (!his.isEmpty() && player.hasNonNull("player_id")) {
                positions.put(player.get("player_id").asText(), his);
            }
        }
        return positions;
    }
}
