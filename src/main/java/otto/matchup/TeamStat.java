package otto.matchup;

import java.util.List;
import java.util.OptionalDouble;
import java.util.function.Function;
import java.util.function.ToIntFunction;

import otto.nflverse.FeedId;

/** The stats Otto ranks every team on from its plays, on one side of the ball, season to date. */
public enum TeamStat implements RankedStat {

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
