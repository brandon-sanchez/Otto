package otto.ask;

import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import otto.directory.PlayerHealth;
import otto.league.LeagueWeek;
import otto.market.MarketValuation;
import otto.sleeper.SourceResult;
import otto.snapshot.RosterSnapshot;

/**
 * Picks the player a team that is out of it should sell to one that is
 * still playing to win: an older starter, whose value won't last until
 * the seller is good again.
 */
@Component
class VeteranToSell {

    private static final Map<String, Double> LOSES_VALUE_FROM_AGE =
            Map.of("QB", 35.0, "RB", 28.0, "WR", 30.0, "TE", 31.0);

    private final MarketValuation valuation;

    VeteranToSell(MarketValuation valuation) {
        this.valuation = valuation;
    }

    /**
     * Returns the full name of the most valuable older player in the
     * team's lineup who is healthy enough to play, or empty when it starts
     * none or no market list answers.
     *
     * <p>Side effects: the market value reads of {@link MarketValuation#rostered}.
     */
    Optional<String> find(LeagueWeek league, RosterSnapshot team, Instant now) {
        if (!(valuation.rostered(league.league(), league.rosters(), now)
                instanceof SourceResult.Ok<MarketValuation.LeagueValues> ok)) {
            return Optional.empty();
        }
        Map<String, Integer> values = ok.value().values();
        Map<String, Double> ages = ok.value().ages();
        return Set.copyOf(team.starters()).stream()
                .filter(id -> values.getOrDefault(id, 0) > 0)
                .filter(id -> ages.getOrDefault(id, 0.0) >= LOSES_VALUE_FROM_AGE.getOrDefault(
                        team.playerPositions().getOrDefault(id, ""), Double.MAX_VALUE))
                .filter(id -> !team.playerHealth().getOrDefault(id, PlayerHealth.ACTIVE)
                        .rulesOutPlaying())
                .max(Comparator.comparing(values::get))
                .flatMap(id -> Optional.ofNullable(team.playerNames().get(id)));
    }
}
