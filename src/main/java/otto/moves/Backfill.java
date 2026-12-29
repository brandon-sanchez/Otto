package otto.moves;

import java.util.Optional;

/**
 * Who took a player's work in his team's latest game after he went on
 * injured reserve.
 *
 * @param seasonOver whether his team has too few games left for him to
 *        come back in the regular season
 * @param pickup the free agent worth adding
 * @param other the teammate who shared the work with him, empty when he
 *        did most of it
 * @param lastWeek whether that game was in the week before this one
 */
record Backfill(String hurt, String team, boolean seasonOver, boolean runningBack, Teammate pickup,
        Optional<Teammate> other, int week, boolean lastWeek) {

    record Teammate(String player, Workload.Line line) {
    }
}
