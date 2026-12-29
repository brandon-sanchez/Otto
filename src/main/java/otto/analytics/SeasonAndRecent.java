package otto.analytics;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import otto.advice.Ordinal;
import otto.matchup.PlayerStat;
import otto.matchup.Position;
import otto.matchup.Ranking;
import otto.matchup.WeekSpan;
import otto.nflverse.PlayerUsage;
import otto.nflverse.UsageTotals;

/**
 * One player's figures over the season and over its last four weeks.
 *
 * @param season its value is never null
 * @param recentWeeks empty until the season is more than four weeks old
 */
record SeasonAndRecent<T>(PlayerUsage usage, UsageTotals.Part<T> season,
        Optional<WeekSpan> recentWeeks, UsageTotals.Part<T> recent) {

    private static final String LAST_FOUR_WEEKS = "LastFourWeeks";

    /** Returns empty when no stored source holds the figure for any of his games. */
    static <T> Optional<SeasonAndRecent<T>> of(Subject subject, String gsisId,
            Function<UsageTotals, UsageTotals.Part<T>> figure) {
        return subject.sources().usage().flatMap(usage -> {
            List<PlayerUsage.Game> games = usage.games(gsisId);
            Optional<WeekSpan> recentWeeks = subject.sources().recentWeeks();
            UsageTotals.Part<T> season = figure.apply(UsageTotals.of(games));
            UsageTotals.Part<T> recent = figure.apply(UsageTotals.of(games.stream()
                    .filter(game -> recentWeeks.filter(span -> span.contains(game.week()))
                            .isPresent())
                    .toList()));
            return season.value() == null ? Optional.empty()
                    : Optional.of(new SeasonAndRecent<>(usage, season, recentWeeks, recent));
        });
    }

    /** Adds the figure in words for the season, and for the last four weeks once they differ. */
    void describe(Map<String, String> facts, String fact,
            Function<UsageTotals.Part<T>, String> words) {
        facts.put(fact, words.apply(season));
        if (recentWeeks.isPresent()) {
            facts.put(fact + LAST_FOUR_WEEKS, recent.value() == null
                    ? "unknown: no stored game of his in those weeks" : words.apply(recent));
        }
    }

    void describeWeeks(Map<String, String> facts) {
        facts.put("weeks", UsageFactProvider.weeks(usage.season(), usage.priorSeasonFinal(),
                season));
        recentWeeks.ifPresent(span -> facts.put("lastFourWeeks",
                "weeks %d to %d".formatted(span.first(), span.last())));
    }

    /**
     * Adds the player's rank at his position this season, such as "4th of 33
     * quarterbacks with at least 70 dropbacks", or why he has none.
     */
    static void describeRank(Map<String, String> facts, String fact, Subject subject,
            PlayerStat stat, Position position, String gsisId) {
        subject.sources().rankings().players(stat, position).ifPresent(ranking ->
                facts.put(fact + "Rank", ranking.placement(gsisId)
                        .map(placement -> "%s %s".formatted(Ordinal.of(placement.rank()),
                                ranking.population().describe()))
                        .orElseGet(() -> ranking.unranked().stream()
                                .filter(entry -> entry.id().equals(gsisId)
                                        && entry.reason() == Ranking.Reason.BELOW_MINIMUM)
                                .findFirst()
                                .map(_ -> "none: a rank needs at least %d %s".formatted(
                                        ranking.population().minimumSample(), stat.sampleUnit()))
                                .orElse("none: nflverse doesn't list him among the %s it ranks"
                                        .formatted(position.plural())))));
    }
}
