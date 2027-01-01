package otto.odds;

import java.util.Arrays;
import java.util.OptionalDouble;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/**
 * Plays out the rest of a league's regular season many times.
 *
 * <p>A team's score in a week is centered on the league's average so far,
 * moved half by how its lineup projects against the league that week and
 * half by how it has scored against the league, and it swings as much as
 * scores in the league have. One more error stays with a team through a
 * whole run, because a projection that is wrong about a team stays wrong.
 */
final class SeasonSimulation {

    static final int RUNS = 10_000;

    private static final double LASTING_ERROR = 8;

    private static final double WEEKS_THE_AVERAGE_COUNTS_FOR = 4;

    private static final double SMALLEST_SWING = 1;

    private static final double RAREST_RESULT = 0.01;

    private SeasonSimulation() {
    }

    /**
     * What the runs came to.
     *
     * @param madeIt the runs in which each team made the playoffs
     * @param won the runs in which the followed team won each week left
     * @param wonAndMadeIt the same, counting only runs it made the playoffs in
     */
    record Outcome(int runs, int[] madeIt, int[] won, int[] wonAndMadeIt) {

        double chance(int team) {
            return (double) madeIt[team] / runs;
        }

        double chanceIfWon(int week) {
            return (double) wonAndMadeIt[week] / Math.max(1, won[week]);
        }

        double chanceIfLost(int team, int week) {
            return (double) (madeIt[team] - wonAndMadeIt[week]) / Math.max(1, runs - won[week]);
        }

        /**
         * Returns how much more often the followed team makes it after winning that
         * week than after losing, or empty when it nearly always gets the same
         * result, because too few runs then show what the other one leads to.
         */
        OptionalDouble swing(int team, int week) {
            int rarer = Math.min(won[week], runs - won[week]);
            return rarer < RAREST_RESULT * runs ? OptionalDouble.empty()
                    : OptionalDouble.of(chanceIfWon(week) - chanceIfLost(team, week));
        }
    }

    /**
     * Plays the season out.
     *
     * @param followed the team whose week by week results are kept
     * @param seed the same seed draws the same luck for every team and
     *        week, so two seasons run on one seed differ only by what
     *        differs between them
     */
    static Outcome play(RemainingSeason season, int followed, long seed, int runs) {
        int teams = season.teams();
        int weeks = season.weeksLeft();
        double[][] expected = expected(season);
        double swing = Math.max(SMALLEST_SWING, swing(season));
        double[] winsNow = IntStream.range(0, teams).mapToDouble(season::wins).toArray();
        double[] pointsNow = IntStream.range(0, teams).mapToDouble(season::points).toArray();

        SplittableRandom random = new SplittableRandom(seed);
        int[] madeIt = new int[teams];
        int[] won = new int[weeks];
        int[] wonAndMadeIt = new int[weeks];
        double[] lasting = new double[teams];
        double[] scored = new double[teams];
        boolean[] followedWon = new boolean[weeks];
        for (int run = 0; run < runs; run++) {
            double[] wins = winsNow.clone();
            double[] points = pointsNow.clone();
            for (int team = 0; team < teams; team++) {
                lasting[team] = LASTING_ERROR * random.nextGaussian();
            }
            for (int week = 0; week < weeks; week++) {
                int[] opponents = season.opponents()[season.weeksPlayed() + week];
                for (int team = 0; team < teams; team++) {
                    scored[team] = expected[week][team] + lasting[team]
                            + swing * random.nextGaussian();
                    points[team] += scored[team];
                }
                for (int team = 0; team < teams; team++) {
                    if (scored[team] > scored[opponents[team]]) {
                        wins[team]++;
                    }
                }
                followedWon[week] = scored[followed] > scored[opponents[followed]];
            }
            for (int team = 0; team < teams; team++) {
                if (finishesIn(team, wins, points, season.playoffTeams())) {
                    madeIt[team]++;
                }
            }
            boolean followedIn = finishesIn(followed, wins, points, season.playoffTeams());
            for (int week = 0; week < weeks; week++) {
                if (followedWon[week]) {
                    won[week]++;
                    wonAndMadeIt[week] += followedIn ? 1 : 0;
                }
            }
        }
        return new Outcome(runs, madeIt, won, wonAndMadeIt);
    }

    private static double[][] expected(RemainingSeason season) {
        int teams = season.teams();
        int played = season.weeksPlayed();
        double average = average(season.scores());
        double[][] expected = new double[season.weeksLeft()][teams];
        for (int week = 0; week < season.weeksLeft(); week++) {
            double[] lineups = season.lineups()[week];
            double averageLineup = Arrays.stream(lineups).average().orElseThrow();
            for (int team = 0; team < teams; team++) {
                double scoring = (season.points(team) / played - average)
                        * played / (played + WEEKS_THE_AVERAGE_COUNTS_FOR);
                expected[week][team] = average
                        + 0.5 * (lineups[team] - averageLineup) + 0.5 * scoring;
            }
        }
        return expected;
    }

    private static double swing(RemainingSeason season) {
        double average = average(season.scores());
        return Math.sqrt(Arrays.stream(season.scores()).flatMapToDouble(Arrays::stream)
                .map(score -> (score - average) * (score - average)).average().orElseThrow());
    }

    private static double average(double[][] scores) {
        return Arrays.stream(scores).flatMapToDouble(Arrays::stream).average().orElseThrow();
    }

    private static boolean finishesIn(int team, double[] wins, double[] points, int spots) {
        int ahead = 0;
        for (int other = 0; other < wins.length; other++) {
            if (wins[other] > wins[team]
                    || wins[other] == wins[team] && points[other] > points[team]) {
                ahead++;
            }
        }
        return ahead < spots;
    }
}
