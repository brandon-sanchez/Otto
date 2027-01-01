package otto.recap;

import java.util.Set;

import otto.lineup.PlayerPositions;

/**
 * One player in a fantasy lineup.
 *
 * @param gsisId his id in nflverse's files; null when nflverse has none for him,
 *        as for a team defense
 * @param name his name, or words that start a sentence for a starter without one,
 *        such as "The Bills defense"
 * @param position his position in Sleeper's letters; null when Otto can't tell who he is
 * @param team the NFL team he was on that week, in Sleeper's codes, or null without one
 */
public record FantasyStarter(String gsisId, String name, String position, String team) {

    private static final Set<String> KICKING_AND_TEAM_DEFENSE = Set.of(PlayerPositions.KICKER,
            PlayerPositions.DEFENSE);
    private static final String FULLBACK = "FB";

    /** Where a starter's points come from. */
    enum Unit {
        OFFENSE,
        KICKER_OR_TEAM_DEFENSE,
        DEFENDER
    }

    Unit unit() {
        if (position == null || PlayerPositions.SKILL.contains(position)
                || FULLBACK.equals(position)) {
            return Unit.OFFENSE;
        }
        return KICKING_AND_TEAM_DEFENSE.contains(position) ? Unit.KICKER_OR_TEAM_DEFENSE
                : Unit.DEFENDER;
    }

    /** Returns whether his points come from plays Otto can see, the ones with the ball. */
    public boolean playsOffense() {
        return unit() == Unit.OFFENSE;
    }
}
