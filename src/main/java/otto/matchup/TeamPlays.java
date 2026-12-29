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
