package otto.nflverse;

import java.util.OptionalDouble;

/**
 * How far downfield a player is targeted and how often he breaks a long
 * gain, summed over one game or several.
 *
 * @param measuredTargets his targets the play-by-play gives a distance
 * @param airYards the air yards of those targets
 * @param longReceptions his catches of {@value #LONG_GAIN} yards or more
 * @param explosiveRuns his runs of {@value #EXPLOSIVE_RUN} yards or more
 * @param longRuns the explosive runs that made {@value #LONG_GAIN} yards or more
 */
public record BigPlays(int measuredTargets, int airYards, int longReceptions, int explosiveRuns,
        int longRuns) {

    /** The yards that make a catch explosive and a run long. */
    public static final int LONG_GAIN = 20;

    public static final int EXPLOSIVE_RUN = 10;

    static final BigPlays NONE = new BigPlays(0, 0, 0, 0, 0);

    static BigPlays of(PlayByPlay.Opportunity play) {
        int yards = play.yards() == null ? 0 : play.yards();
        return switch (play.kind()) {
            case TARGET -> new BigPlays(play.airYards() == null ? 0 : 1,
                    play.airYards() == null ? 0 : play.airYards(),
                    yards >= LONG_GAIN ? 1 : 0, 0, 0);
            case CARRY -> new BigPlays(0, 0, 0, yards >= EXPLOSIVE_RUN ? 1 : 0,
                    yards >= LONG_GAIN ? 1 : 0);
        };
    }

    BigPlays plus(BigPlays other) {
        return new BigPlays(measuredTargets + other.measuredTargets, airYards + other.airYards,
                longReceptions + other.longReceptions, explosiveRuns + other.explosiveRuns,
                longRuns + other.longRuns);
    }

    /** Returns the mean air yards of his targets; empty when none has a distance. */
    public OptionalDouble averageDepthOfTarget() {
        return measuredTargets == 0 ? OptionalDouble.empty()
                : OptionalDouble.of((double) airYards / measuredTargets);
    }

    /** Returns his long catches plus his explosive runs. */
    public int explosivePlays() {
        return longReceptions + explosiveRuns;
    }
}
