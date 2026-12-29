package otto.matchup;

import java.util.List;

import otto.nflverse.FeedId;
import otto.nflverse.PlayByPlay;

/** The stats Otto ranks an offense on, from its own play-calling. */
public enum OffenseStat implements RankedStat {

    /**
     * How much more often an offense passes than nflverse expects from
     * the down, distance, score and clock, in percentage points, over the
     * neutral plays {@link PlayByPlay.NeutralPlays} counts. Rank 1 is the
     * most pass-heavy offense.
     */
    PASS_RATE_OVER_EXPECTED("pass rate over expected", List.of(FeedId.PLAY_BY_PLAY));

    /** What counts as a neutral play, in words fit to show the user. */
    public static final String NEUTRAL_PLAYS = ("neutral plays have a win probability of %.0f%% "
            + "to %.0f%% and more than %d minutes left in the half").formatted(
                    100 * PlayByPlay.NEUTRAL_MIN_WIN_PROBABILITY,
                    100 * PlayByPlay.NEUTRAL_MAX_WIN_PROBABILITY,
                    PlayByPlay.TWO_MINUTE_DRILL_SECONDS / 60);

    private final String label;
    private final List<FeedId> feeds;

    OffenseStat(String label, List<FeedId> feeds) {
        this.label = label;
        this.feeds = feeds;
    }

    @Override
    public String label() {
        return label;
    }

    /**
     * {@link Ranking} reverses this for running backs, who lose carries when a
     * team passes more.
     */
    @Override
    public Direction direction() {
        return Direction.HIGHER_IS_BETTER;
    }

    @Override
    public String sampleUnit() {
        return "neutral plays";
    }

    @Override
    public int minimumSample(int weeks) {
        return 1;
    }

    @Override
    public boolean highestRanksFirst() {
        return true;
    }

    /** The value is a difference in percentage points, not a share. */
    @Override
    public boolean percentage() {
        return false;
    }

    @Override
    public List<FeedId> feeds() {
        return feeds;
    }
}
