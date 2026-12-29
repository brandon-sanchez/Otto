package otto.nflverse;

import java.time.Instant;
import java.util.List;

/**
 * The stored, trimmed nflverse snap counts: one row per skill player,
 * fullbacks included, per regular-season game.
 *
 * @param priorSeasonFinal true when the current season has no played
 *        week yet, so these rows are last season's final record
 */
public record SnapCounts(String season, boolean priorSeasonFinal, Instant assetUpdatedAt, Instant checkedAt,
        Coverage coverage,
        List<SnapLine> rows) implements NflverseFeed {

    /**
     * One player's offensive snaps in one game.
     *
     * @param pfrId his Pro Football Reference id, which the player register and
     *        the Player-ID Map also carry
     * @param position QB, RB, FB, WR or TE
     * @param team his team, in Sleeper's codes
     * @param offenseSnaps the offensive snaps he played
     * @param offensePct his share of his team's offensive snaps, from 0 to 1
     */
    public record SnapLine(String pfrId, String position, String team, int week, int offenseSnaps,
            double offensePct, String gameId) {
    }

    /**
     * Returns true when fullbacks are among the rows. An older stored copy
     * left them out, so its backs' snaps don't add up.
     */
    public boolean listsEveryBack() {
        return coverage != null && coverage.contentVersion() >= SnapCountsFeed.WITH_FULLBACKS;
    }

    public int newestWeek() {
        return rows.stream().mapToInt(SnapLine::week).max().orElse(0);
    }

}
