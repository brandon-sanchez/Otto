package otto.matchup;

import java.util.List;
import java.util.OptionalDouble;
import java.util.function.Function;
import java.util.function.ToIntFunction;

import otto.nflverse.FeedId;

/** The stats Otto ranks every team on from its plays, on one side of the ball, season to date. */
public enum TeamStat implements RankedStat {

    /** Sacks per dropback, less the ones FTN blames on the quarterback. */
    SACK_RATE_ALLOWED(Side.OFFENSE, "sack rate allowed", Direction.HIGHER_IS_WORSE, "dropbacks",
            TeamPlays::lineSacks, List.of(FeedId.FTN_CHARTING, FeedId.PLAY_BY_PLAY)),

    /** Dropbacks on which its quarterback was hit. */
    QB_HIT_RATE_ALLOWED(Side.OFFENSE, "quarterback hit rate allowed", Direction.HIGHER_IS_WORSE,
            "dropbacks", TeamPlays::quarterbackHits, List.of(FeedId.PLAY_BY_PLAY)),

    /** Dropbacks on which its quarterback was hit or sacked. */
    HIT_OR_SACK_RATE_ALLOWED(Side.OFFENSE, "quarterback hit or sacked",
            Direction.HIGHER_IS_WORSE, "dropbacks", TeamPlays::hitOrSacked,
            List.of(FeedId.PLAY_BY_PLAY)),

    /** Its designed runs that gained nothing or lost yards. */
    STUFF_RATE_ALLOWED(Side.OFFENSE, "runs stuffed for no gain or a loss",
            Direction.HIGHER_IS_WORSE, "carries", TeamPlays::stuffedRuns,
            List.of(FeedId.PLAY_BY_PLAY)),

    /** Adjusted line yards per designed run it ran. */
    LINE_YARDS(Side.OFFENSE, "line yards per carry", Direction.HIGHER_IS_BETTER, "carries", false,
            TeamPlays::lineYards, TeamPlays::measuredRunCount, List.of(FeedId.PLAY_BY_PLAY)),

    /** Sacks per opposing dropback. */
    SACK_RATE(Side.DEFENSE, "sack rate", Direction.HIGHER_IS_WORSE, "dropbacks",
            TeamPlays::sacks, List.of(FeedId.PLAY_BY_PLAY)),

    /** Opposing dropbacks on which it hit the quarterback. */
    QB_HIT_RATE(Side.DEFENSE, "quarterback hit rate", Direction.HIGHER_IS_WORSE, "dropbacks",
            TeamPlays::quarterbackHits, List.of(FeedId.PLAY_BY_PLAY)),

    /** Opposing dropbacks on which it hit or sacked the quarterback. */
    HIT_OR_SACK_RATE(Side.DEFENSE, "quarterback hit or sacked", Direction.HIGHER_IS_WORSE,
            "dropbacks", TeamPlays::hitOrSacked, List.of(FeedId.PLAY_BY_PLAY)),

    /** Opposing designed runs it held to nothing or a loss. */
    STUFF_RATE(Side.DEFENSE, "runs stuffed for no gain or a loss", Direction.HIGHER_IS_WORSE,
            "carries", TeamPlays::stuffedRuns, List.of(FeedId.PLAY_BY_PLAY)),

    /** Adjusted line yards per designed run it faced. */
    LINE_YARDS_ALLOWED(Side.DEFENSE, "line yards allowed per carry", Direction.HIGHER_IS_BETTER,
            "carries", false, TeamPlays::lineYards, TeamPlays::measuredRunCount,
            List.of(FeedId.PLAY_BY_PLAY)),

    /** Opposing runs into eight or more defenders in the box, from FTN's charting. */
    LOADED_BOX_RATE(Side.DEFENSE, "share of runs with 8 or more in the box",
            Direction.HIGHER_IS_WORSE, "carries", TeamPlays::loadedBoxes,
            List.of(FeedId.FTN_CHARTING, FeedId.PLAY_BY_PLAY));

    /** Which of a team's units a stat measures, which decides what rank 1 means. */
    public enum Side {
        /** The offense, ranked best first. */
        OFFENSE,
        /** The defense, ranked toughest first, as every {@link DefenseStat} is. */
        DEFENSE
    }

    private final Side side;
    private final String label;
    private final Direction direction;
    private final String sampleUnit;
    private final boolean percentage;
    private final Function<TeamPlays, OptionalDouble> value;
    private final ToIntFunction<TeamPlays> sample;
    private final List<FeedId> feeds;

    TeamStat(Side side, String label, Direction direction, String sampleUnit,
            Function<TeamPlays, Rate> rate, List<FeedId> feeds) {
        this(side, label, direction, sampleUnit, true, plays -> rate.apply(plays).value(),
                plays -> rate.apply(plays).of(), feeds);
    }

    TeamStat(Side side, String label, Direction direction, String sampleUnit, boolean percentage,
            Function<TeamPlays, OptionalDouble> value, ToIntFunction<TeamPlays> sample,
            List<FeedId> feeds) {
        this.side = side;
        this.label = label;
        this.direction = direction;
        this.sampleUnit = sampleUnit;
        this.percentage = percentage;
        this.value = value;
        this.sample = sample;
        this.feeds = feeds;
    }

    public Side side() {
        return side;
    }

    /** Returns the stat over the plays; empty when none of them measures it. */
    public OptionalDouble value(TeamPlays plays) {
        return value.apply(plays);
    }

    /** Returns how many of the plays measure the stat, in {@link #sampleUnit()}. */
    public int sample(TeamPlays plays) {
        return sample.applyAsInt(plays);
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public Direction direction() {
        return direction;
    }

    @Override
    public String sampleUnit() {
        return sampleUnit;
    }

    @Override
    public int minimumSample(int weeks) {
        return 1;
    }

    @Override
    public boolean highestRanksFirst() {
        return (side == Side.DEFENSE) == (direction == Direction.HIGHER_IS_WORSE);
    }

    @Override
    public boolean percentage() {
        return percentage;
    }

    @Override
    public List<FeedId> feeds() {
        return feeds;
    }
}
