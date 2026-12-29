package otto.analytics;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import otto.advice.EvidenceItem;

/**
 * Every fact Otto holds about one player for one week, and the gaps.
 *
 * @param facts in {@link PlayerFact.Kind} order
 * @param readAt when the sources were read
 */
public record PlayerFacts(String playerId, String name, List<PlayerFact> facts, Instant readAt) {

    private static final String UNKNOWN = "unknown: ";

    public PlayerFacts {
        facts = facts.stream().sorted(Comparator.comparing(PlayerFact::kind)).toList();
    }

    PlayerFacts only(Set<PlayerFact.Kind> kinds) {
        return new PlayerFacts(playerId, name,
                facts.stream().filter(fact -> kinds.contains(fact.kind())).toList(), readAt);
    }

    /**
     * Returns the facts as evidence a recommendation may quote: one item a
     * known fact, then one {@code unknown-<playerId>} item naming every
     * gap and its reason when there are any.
     */
    public List<EvidenceItem> evidence() {
        List<EvidenceItem> items = new ArrayList<>();
        Map<String, String> gaps = new LinkedHashMap<>();
        for (PlayerFact fact : facts) {
            switch (fact) {
                case PlayerFact.Known known -> items.add(known.item());
                case PlayerFact.Unknown unknown ->
                    gaps.put(unknown.missing(), UNKNOWN + unknown.reason());
            }
        }
        if (!gaps.isEmpty()) {
            gaps.put("subject", name);
            items.add(new EvidenceItem("unknown-" + playerId, "otto:player-analytics",
                    Optional.empty(), readAt, "what no stored source says about him", gaps));
        }
        return List.copyOf(items);
    }
}
