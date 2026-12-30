package otto.recap;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import otto.lineup.LeagueScoring;
import otto.nflverse.PlayByPlay;
import otto.recap.WeekMatchup.Side;
import otto.recap.WeekMatchup.Started;

/** Explains one week of the user's league through the plays that decided it. */
public final class WeekRecaps {

    static final int TOP_PLAYS = 3;

    private static final double WORTH_MENTIONING = 1.0;

    private WeekRecaps() {
    }

    /** How much one play had to do with the result. */
    enum Turned {
        /** Take the winner's biggest play away and the other team wins. */
        ONE_PLAY,
        /** It would take more than one. */
        A_FEW_PLAYS,
        /** Take away the winner's {@value #TOP_PLAYS} biggest and they still win. */
        NOT_PLAYS
    }

    /**
     * @param yours the plays that scored for the user's lineup, most points first
     * @param theirs the same for the opponent's
     * @param turned how much one play mattered to whoever is ahead
     * @param wiped the touchdowns a penalty took back from the losing side
     * @param unexplained starters whose plays don't add up to what they scored
     */
    record Facts(WeekMatchup week, List<ScoringPlay> yours, List<ScoringPlay> theirs,
            Turned turned, List<LostTouchdown> wiped, List<Unexplained> unexplained) {

        /** Returns the plays of whoever won, or is ahead while games are missing. */
        List<ScoringPlay> best() {
            return week.won() ? yours : theirs;
        }
    }

    record Unexplained(String player, double points) {
    }

    /**
     * Says how the user's week was won or lost.
     *
     * @return the answer, and the biggest plays on both sides behind it
     */
    public static Explanation explain(WeekMatchup week, PlayByPlay plays, LeagueScoring scoring,
            Instant now) {
        List<ScoringPlay> yours = PlayPoints.of(plays, week.week(), week.user().starters(),
                scoring);
        List<ScoringPlay> theirs = PlayPoints.of(plays, week.week(), week.opponent().starters(),
                scoring);
        Side loser = week.won() ? week.opponent() : week.user();
        Facts facts = new Facts(week, yours, theirs,
                turned(week.margin(), week.won() ? yours : theirs),
                PlayPoints.lost(plays, week.week(), loser.starters(), scoring),
                week.missingKickoffs().isEmpty()
                        ? Stream.concat(unexplained(week.user(), yours),
                                unexplained(week.opponent(), theirs)).toList() : List.of());
        return new Explanation(WeekRecapWording.message(facts, now),
                WeekRecapWording.plays(facts));
    }

    static Turned turned(double margin, List<ScoringPlay> winners) {
        double biggest = winners.isEmpty() ? 0 : winners.getFirst().points();
        double together = winners.stream().limit(TOP_PLAYS).mapToDouble(ScoringPlay::points).sum();
        return biggest > margin ? Turned.ONE_PLAY
                : together > margin ? Turned.A_FEW_PLAYS : Turned.NOT_PLAYS;
    }

    private static Stream<Unexplained> unexplained(Side side, List<ScoringPlay> plays) {
        return side.lineup().stream().filter(started -> started.starter().gsisId() != null)
                .map(started -> new Unexplained(started.starter().name(),
                        started.points() - fromPlays(started, plays)))
                .filter(left -> Math.abs(left.points()) >= WORTH_MENTIONING);
    }

    private static double fromPlays(Started started, List<ScoringPlay> plays) {
        return plays.stream().flatMap(play -> play.credits().stream())
                .filter(credit -> credit.starter().equals(started.starter()))
                .mapToDouble(ScoringPlay.Credit::points).sum();
    }
}
