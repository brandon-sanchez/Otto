package otto.analytics;

import java.util.List;

/** One source of facts about a player; {@link PlayerAnalytics} uses every one that is a bean. */
interface FactProvider {

    /**
     * Returns what this source holds about the player. A fact that applies
     * to his position and has nothing stored is {@link PlayerFact.Unknown},
     * never left out.
     */
    List<PlayerFact> about(Subject subject);
}
