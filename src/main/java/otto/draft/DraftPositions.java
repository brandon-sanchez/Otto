package otto.draft;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import otto.market.MarketFormat;

/**
 * Where people have been drafting each player on Sleeper, as Otto stored it.
 * It is what drafters did on average, never a prediction.
 *
 * @param season the season the drafts were for
 * @param askedAt when Sleeper was last asked, whether or not it answered
 * @param readAt when these positions arrived, null before the first answer
 * @param byPlayer Sleeper player id to his average pick in each kind of
 *        league; a player nobody drafts in one is missing from it
 */
record DraftPositions(String season, Instant askedAt, Instant readAt,
        Map<String, Map<League, Double>> byPlayer) {

    DraftPositions {
        byPlayer = byPlayer == null ? Map.of() : byPlayer;
    }

    enum League {
        STANDARD("adp_std"),
        HALF_PPR("adp_half_ppr"),
        PPR("adp_ppr"),
        SUPERFLEX("adp_2qb"),
        DYNASTY_STANDARD("adp_dynasty_std"),
        DYNASTY_HALF_PPR("adp_dynasty_half_ppr"),
        DYNASTY_PPR("adp_dynasty_ppr"),
        DYNASTY_SUPERFLEX("adp_dynasty_2qb");

        private final String stat;

        League(String stat) {
            this.stat = stat;
        }

        String stat() {
            return stat;
        }

        /** Sleeper splits a league that can start two quarterbacks no further by scoring. */
        static League of(MarketFormat format) {
            if (format.quarterbacks() == 2) {
                return format.dynasty() ? DYNASTY_SUPERFLEX : SUPERFLEX;
            }
            return switch (format.ppr().toPlainString()) {
                case "0" -> format.dynasty() ? DYNASTY_STANDARD : STANDARD;
                case "0.5" -> format.dynasty() ? DYNASTY_HALF_PPR : HALF_PPR;
                default -> format.dynasty() ? DYNASTY_PPR : PPR;
            };
        }
    }

    Optional<Double> of(String playerId, League league) {
        return Optional.ofNullable(byPlayer.getOrDefault(playerId, Map.of()).get(league));
    }
}
