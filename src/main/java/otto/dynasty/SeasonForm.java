package otto.dynasty;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import otto.lineup.LeagueScoring;
import otto.nflverse.WeeklyStats;

/**
 * What a player has done this season against everyone at his position, in
 * the league's scoring.
 *
 * @param rank his place in points per game at his position, 1 for the best
 */
record SeasonForm(String position, int games, double pointsPerGame, int rank, double carries,
        double rushingYards, double catches, double receivingYards) {

    /** Fewer games than this say too little to rank him. */
    private static final int MIN_GAMES = 6;

    private static final int STAR_RANK = 12;

    private static final Map<String, Integer> STARTERS = Map.of("RB", 36, "WR", 48, "TE", 18);

    /**
     * Returns empty when he plays another position, has played fewer than
     * {@value #MIN_GAMES} games or isn't good enough to start in fantasy, and
     * when the league's scoring isn't known.
     */
    static Optional<SeasonForm> of(WeeklyStats stats, String gsisId, LeagueScoring scoring) {
        List<WeeklyStats.StatLine> his = stats.rows().stream()
                .filter(line -> line.gsisId().equals(gsisId)).toList();
        if (scoring.isEmpty() || his.size() < MIN_GAMES || !STARTERS.containsKey(his.getFirst().position())) {
            return Optional.empty();
        }
        String position = his.getFirst().position();
        Map<String, List<WeeklyStats.StatLine>> byPlayer = stats.rows().stream()
                .filter(line -> position.equals(line.position()))
                .collect(Collectors.groupingBy(WeeklyStats.StatLine::gsisId));
        double average = average(his, scoring);
        int rank = 1 + (int) byPlayer.values().stream().filter(games -> games.size() >= MIN_GAMES)
                .filter(games -> average(games, scoring) > average).count();
        return rank > STARTERS.get(position) ? Optional.empty()
                : Optional.of(new SeasonForm(position, his.size(), average, rank,
                        total(his, "rush_att"), total(his, "rush_yd"), total(his, "rec"),
                        total(his, "rec_yd")));
    }

    boolean star() {
        return rank <= STAR_RANK;
    }

    private static double average(List<WeeklyStats.StatLine> games, LeagueScoring scoring) {
        return games.stream().mapToDouble(line ->
                scoring.price(line.stats(), line.position()).orElse(0.0)).average().orElse(0);
    }

    private static double total(List<WeeklyStats.StatLine> games, String stat) {
        return games.stream().mapToDouble(line -> line.stats().getOrDefault(stat, 0.0)).sum();
    }
}
