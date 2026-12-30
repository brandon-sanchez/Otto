package otto.draft;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * How often players drafted at a position in an NFL round became a fantasy
 * starter within three years, counted over the drafts of 2017 to 2023. A
 * starter is a top-24 season at running back or receiver, or a top-12 season
 * at quarterback or tight end, in full-PPR points.
 *
 * @param round the NFL round, where 4 stands for round 4 and later
 */
record HitRate(String position, int round, int hits, int drafted) {

    private static final int LATE = 4;

    private static final int SMALL_GROUP = 30;

    private static final double RARE = 0.045;
    private static final double COMMON = 0.35;

    private static final Map<String, List<HitRate>> RATES = Map.of(
            "RB", rates("RB", 9, 11, 14, 17, 10, 23, 10, 105),
            "WR", rates("WR", 17, 27, 9, 39, 8, 32, 4, 124),
            "TE", rates("TE", 7, 9, 6, 14, 3, 20, 3, 60),
            "QB", rates("QB", 10, 24, 1, 5, 0, 10, 1, 40));

    private static List<HitRate> rates(String position, int... counts) {
        return IntStream.rangeClosed(1, LATE).mapToObj(round -> new HitRate(position, round,
                counts[2 * round - 2], counts[2 * round - 1])).toList();
    }

    static HitRate of(String position, int nflRound) {
        return RATES.get(position).get(Math.min(nflRound, LATE) - 1);
    }

    static HitRate late(String position) {
        return of(position, LATE);
    }

    static boolean late(int nflRound) {
        return nflRound >= LATE;
    }

    double share() {
        return (double) hits / drafted;
    }

    boolean smallGroup() {
        return drafted < SMALL_GROUP;
    }

    boolean rare() {
        return share() < RARE;
    }

    boolean uncommon() {
        return share() <= COMMON;
    }

    /** Returns the share the way people say it, such as "about 1 time in 10". */
    String howOften() {
        return uncommon() ? "about 1 time in " + (long) Math.rint(1 / share())
                : "about %d times in 10".formatted(Math.round(share() * 10));
    }

    /** Returns the NFL rounds as they follow "drafted in", such as "round 4 or later". */
    String rounds() {
        return "round " + round + (round == LATE ? " or later" : "");
    }
}
