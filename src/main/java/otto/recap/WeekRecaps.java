package otto.recap;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

import otto.lineup.LeagueScoring;
import otto.nflverse.PlayByPlay;
import otto.recap.WeekMatchup.Side;
import otto.recap.WeekMatchup.Started;

/** Explains one matchup of the user's league through the plays that decided it. */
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
        NOT_PLAYS,
        /** The lineups alone would have given another result. */
        COMMISSIONER
    }

    /**
     * @param yours the plays that scored for the user's lineup, most points first
     * @param theirs the same for the opponent's
     * @param turned how much one play mattered to whoever is ahead
     * @param wiped the touchdowns a penalty took back from the losing side
     * @param unexplained starters whose plays don't add up to what they scored; only
     *        kickers and defenses while games are missing
     */
    record Facts(WeekMatchup week, List<ScoringPlay> yours, List<ScoringPlay> theirs,
            Turned turned, List<LostTouchdown> wiped, List<Unexplained> unexplained) {

        /** Returns the plays of whoever won, or is ahead while games are missing. */
        List<ScoringPlay> best() {
            return week.won() ? yours : theirs;
        }
    }

    record Unexplained(FantasyStarter starter, double points) {
    }

    private record Played(Side side, List<ScoringPlay> plays) {

        static List<Played> of(List<WeekMatchup> weeks, Function<WeekMatchup, Side> whose,
                PlayByPlay plays, LeagueScoring scoring) {
            return weeks.stream().map(week -> new Played(whose.apply(week), PlayPoints.of(plays,
                    week.week(), whose.apply(week).starters(), scoring))).toList();
        }

        Stream<Unexplained> unexplained() {
            return side.lineup().stream().map(started -> new Unexplained(started.starter(),
                            started.points() - fromPlays(started)))
                    .filter(left -> Math.abs(left.points()) >= WORTH_MENTIONING);
        }

        private double fromPlays(Started started) {
            return plays.stream().flatMap(play -> play.credits().stream())
                    .filter(credit -> credit.starter().equals(started.starter()))
                    .mapToDouble(ScoringPlay.Credit::points).sum();
        }
    }

    /**
     * Says how the user's matchup was won or lost, or how it stands when it isn't over.
     *
     * @param weeks the matchup's week, or both weeks of a two-week playoff round
     * @return the answer, and the biggest plays on both sides behind it
     */
    public static Explanation explain(List<WeekMatchup> weeks, PlayByPlay plays,
            LeagueScoring scoring, Instant now) {
        Facts facts = facts(weeks, plays, scoring);
        return new Explanation(WeekRecapWording.message(facts, now),
                WeekRecapWording.plays(facts));
    }

    /**
     * Picks the loss whose score would have beaten the most other teams, and the
     * closer one of two that match. A matchup that isn't over, or has games or plays
     * missing, isn't considered.
     *
     * @param matchups each as {@link #explain} takes it
     * @return the answer, and the biggest plays on both sides behind it; empty when
     *         no week is complete
     */
    public static Optional<Explanation> worstBeat(List<List<WeekMatchup>> matchups,
            PlayByPlay plays, LeagueScoring scoring) {
        Map<WeekMatchup, List<WeekMatchup>> complete = new LinkedHashMap<>();
        matchups.forEach(weeks -> complete.put(whole(weeks), weeks));
        complete.keySet().removeIf(week -> week.otherScores().isEmpty()
                || !week.missingKickoffs().isEmpty()
                || week.length() == WeekMatchup.Length.FIRST_OF_TWO);
        if (complete.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(complete.keySet().stream()
                .filter(week -> !week.won() && week.margin() > 0)
                .max(Comparator.comparingDouble(WeekMatchup::shareBeaten)
                        .thenComparing(WeekMatchup::margin, Comparator.reverseOrder()))
                .map(week -> facts(complete.get(week), plays, scoring))
                .map(facts -> new Explanation(WeekRecapWording.worstBeat(facts),
                        WeekRecapWording.plays(facts)))
                .orElseGet(WeekRecapWording::unbeaten));
    }

    private static WeekMatchup whole(List<WeekMatchup> weeks) {
        return weeks.stream().reduce(WeekMatchup::plus).orElseThrow();
    }

    private static Facts facts(List<WeekMatchup> weeks, PlayByPlay plays, LeagueScoring scoring) {
        WeekMatchup week = whole(weeks);
        List<Played> user = Played.of(weeks, WeekMatchup::user, plays, scoring);
        List<Played> opponent = Played.of(weeks, WeekMatchup::opponent, plays, scoring);
        List<ScoringPlay> yours = ranked(user);
        List<ScoringPlay> theirs = ranked(opponent);
        boolean everyPlayIn = week.missingKickoffs().isEmpty();
        return new Facts(week, yours, theirs, turned(week, week.won() ? yours : theirs),
                weeks.stream().flatMap(each -> PlayPoints.lost(plays, each.week(),
                                (week.won() ? each.opponent() : each.user()).starters(), scoring)
                                .stream())
                        .sorted(Comparator.comparingDouble(LostTouchdown::points).reversed())
                        .toList(),
                Stream.concat(user.stream(), opponent.stream()).flatMap(Played::unexplained)
                        .filter(left -> everyPlayIn || !left.starter().playsOffense()).toList());
    }

    private static List<ScoringPlay> ranked(List<Played> weeks) {
        return weeks.stream().flatMap(week -> week.plays().stream())
                .sorted(Comparator.comparingDouble(ScoringPlay::points).reversed()).toList();
    }

    private static Turned turned(WeekMatchup week, List<ScoringPlay> winners) {
        if (week.decidedByCommissioner()) {
            return Turned.COMMISSIONER;
        }
        double biggest = winners.isEmpty() ? 0 : winners.getFirst().points();
        double together = winners.stream().limit(TOP_PLAYS).mapToDouble(ScoringPlay::points).sum();
        return biggest > week.margin() ? Turned.ONE_PLAY
                : together > week.margin() ? Turned.A_FEW_PLAYS : Turned.NOT_PLAYS;
    }
}
