package otto.matchup;

import java.util.List;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import otto.nflverse.FtnCharting.Formation;
import otto.nflverse.FtnCharting.Snap;
import otto.nflverse.PlayByPlay;
import otto.nflverse.PlayByPlay.RunSide;

/**
 * One team's plays on one side of the ball: the plays an offense ran, or the
 * plays a defense faced. Rates about formations and the pass rush count only
 * the plays FTN charted, so an uncharted game is left out instead of counting
 * as a zero.
 *
 * @param passes every dropback, sacks and scrambles included
 * @param runs every designed run
 */
public record TeamPlays(List<Pass> passes, List<Run> runs) {

    private static final int STANDARD_RUSH = 4;

    private static final double LOSS_WEIGHT = 1.2;
    private static final int LAST_FULL_YARD = 4;
    private static final int LAST_HALF_YARD = 10;

    public TeamPlays {
        passes = List.copyOf(passes);
        runs = List.copyOf(runs);
    }

    /** @param snap FTN's charting of the play, or null when it has none */
    public record Pass(PlayByPlay.Dropback play, Snap snap) {
    }

    /** @param snap FTN's charting of the play, or null when it has none */
    public record Run(PlayByPlay.Opportunity play, Snap snap) {
    }

    /** Returns how many of the team's games FTN has charted, out of those played. */
    public Rate gamesCharted() {
        Set<String> played = Stream.concat(passes.stream().map(pass -> pass.play().gameId()),
                runs.stream().map(run -> run.play().gameId())).collect(Collectors.toSet());
        Set<String> charted = Stream.concat(
                passes.stream().filter(pass -> pass.snap() != null)
                        .map(pass -> pass.play().gameId()),
                runs.stream().filter(run -> run.snap() != null)
                        .map(run -> run.play().gameId())).collect(Collectors.toSet());
        return new Rate(charted.size(), played.size());
    }

    /** Returns how often a player went in motion, per charted play. */
    public Rate motion() {
        return Rate.of(snaps(), Snap::motion);
    }

    /** Returns how often the quarterback lined up in the formation, per charted play. */
    public Rate formation(Formation formation) {
        return Rate.of(snaps(), snap -> snap.formation() == formation);
    }

    /** Returns run-pass options per charted play. */
    public Rate runPassOptions() {
        return Rate.of(snaps(), Snap::rpo);
    }

    /** Returns plays run without a huddle, per charted play. */
    public Rate noHuddle() {
        return Rate.of(snaps(), Snap::noHuddle);
    }

    /** Returns play-action passes per charted dropback. */
    public Rate playAction() {
        return Rate.of(chartedPasses(), Snap::playAction);
    }

    /** Returns screen passes per charted dropback. */
    public Rate screens() {
        return Rate.of(chartedPasses(), Snap::screen);
    }

    /** Returns runs into eight or more defenders in the box, per run whose box FTN counted. */
    public Rate loadedBoxes() {
        return Rate.of(runs.stream().map(Run::snap)
                .filter(snap -> snap != null && snap.box() != null).toList(), Snap::loadedBox);
    }

    /** Returns the mean number of pass rushers per dropback; empty when FTN charted none. */
    public OptionalDouble passRushers() {
        return passes.stream().filter(TeamPlays::rushCounted)
                .mapToInt(pass -> pass.snap().passRushers()).average();
    }

    /** Returns sacks per dropback, whoever was to blame. */
    public Rate sacks() {
        return Rate.of(recordedPasses(), pass -> pass.play().sack());
    }

    /** Returns sacks per dropback, less the {@link #quarterbackFaultSacks()}. */
    public Rate lineSacks() {
        Rate all = sacks();
        return new Rate(all.count() - quarterbackFaultSacks(), all.of());
    }

    /** Returns how many sacks FTN blames on the quarterback. */
    public int quarterbackFaultSacks() {
        return Rate.of(recordedPasses(), pass -> pass.play().sack() && pass.snap() != null
                && pass.snap().quarterbackFaultSack()).count();
    }

    /** Returns quarterback hits per dropback. */
    public Rate quarterbackHits() {
        return Rate.of(recordedPasses(), pass -> pass.play().hit());
    }

    /**
     * Returns dropbacks on which the quarterback was hit or sacked. A hurry
     * with no contact is not in it, so it runs lower than a charted pressure
     * rate.
     */
    public Rate hitOrSacked() {
        return Rate.of(recordedPasses(), TeamPlays::hitOrSacked);
    }

    /** Returns {@link #hitOrSacked()} over only the dropbacks with four pass rushers or fewer. */
    public Rate hitOrSackedByFourOrFewer() {
        return Rate.of(recordedPasses().stream().filter(TeamPlays::rushCounted)
                .filter(pass -> pass.snap().passRushers() <= STANDARD_RUSH).toList(),
                TeamPlays::hitOrSacked);
    }

    /** Returns designed runs that gained nothing or lost yards, per designed run. */
    public Rate stuffedRuns() {
        return Rate.of(measuredRuns().toList(), run -> run.play().yards() <= 0);
    }

    /**
     * Returns adjusted line yards per designed run: the yards credited to the
     * blocking rather than the runner. A lost yard counts 1.2 times, a yard up
     * to the 4th in full, the 5th to the 10th half, and the rest nothing. It
     * does not adjust for the opponent or the situation.
     *
     * @return empty when no run's yards are stored
     */
    public OptionalDouble lineYards() {
        return lineYards(measuredRuns());
    }

    /** Returns {@link #lineYards()} over only the runs to one side of the line. */
    public OptionalDouble lineYards(RunSide side) {
        return lineYards(measuredRuns().filter(run -> run.play().side() == side));
    }

    /** Returns how many designed runs {@link #lineYards()} measures. */
    public int measuredRunCount() {
        return (int) measuredRuns().count();
    }

    private static OptionalDouble lineYards(Stream<Run> runs) {
        return runs.mapToDouble(run -> lineCredit(run.play().yards())).average();
    }

    private static double lineCredit(int yards) {
        if (yards < 0) {
            return LOSS_WEIGHT * yards;
        }
        int full = Math.min(yards, LAST_FULL_YARD);
        int half = Math.min(yards, LAST_HALF_YARD) - full;
        return full + half / 2.0;
    }

    private Stream<Run> measuredRuns() {
        return runs.stream().filter(run -> run.play().yards() != null);
    }

    private List<Pass> recordedPasses() {
        return passes.stream()
                .filter(pass -> pass.play().sack() != null && pass.play().hit() != null).toList();
    }

    private static boolean hitOrSacked(Pass pass) {
        return pass.play().sack() || pass.play().hit();
    }

    private List<Snap> chartedPasses() {
        return charted(passes.stream().map(Pass::snap)).toList();
    }

    private List<Snap> snaps() {
        return charted(Stream.concat(passes.stream().map(Pass::snap),
                runs.stream().map(Run::snap))).toList();
    }

    private static Stream<Snap> charted(Stream<Snap> snaps) {
        return snaps.filter(Objects::nonNull).filter(snap -> snap.formation() != null);
    }

    private static boolean rushCounted(Pass pass) {
        return pass.snap() != null && pass.snap().passRushers() != null
                && pass.snap().passRushers() > 0;
    }
}
