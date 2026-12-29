package otto.matchup;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import otto.nflverse.PlayerUsage;

/** Writes a player's work by formation the same way in every piece of evidence. */
public final class FormationFacts {

    private FormationFacts() {
    }

    /**
     * Returns the facts his position can use, each with its sample: a back
     * gets his under-center carries, his yards per carry by box and his
     * play-action targets, and a receiver or tight end his play-action
     * targets. A quarterback has none.
     */
    public static Map<String, String> of(PlayerUsage.Formations work, Position position) {
        Map<String, String> facts = new LinkedHashMap<>();
        if (position == Position.RB) {
            facts.put("underCenterCarries", share(work.underCenterCarries(),
                    work.teamUnderCenterCarries()));
            facts.put("against8OrMoreInTheBox", perCarry(work.loadedBoxYards(),
                    work.loadedBoxCarries()));
            facts.put("againstFewerInTheBox", perCarry(work.otherYards(), work.otherCarries()));
        }
        if (position != Position.QB) {
            facts.put("playActionTargets", share(work.playActionTargets(),
                    work.teamPlayActionTargets()));
        }
        return facts;
    }

    private static String share(int his, int teams) {
        return teams == 0 ? "his team had none" : "%d of his team's %d (%s)".formatted(his, teams,
                RankWords.percent((double) his / teams));
    }

    private static String perCarry(int yards, int carries) {
        return carries == 0 ? "none with a box count and yards stored"
                : String.format(Locale.ROOT, "%.1f yards a carry on %s",
                        (double) yards / carries, RankWords.count(carries, "carries"));
    }
}
