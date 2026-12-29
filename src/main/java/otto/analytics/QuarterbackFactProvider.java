package otto.analytics;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import otto.advice.Ordinal;
import otto.matchup.PlayerStat;
import otto.matchup.Position;
import otto.matchup.RankWords;
import otto.matchup.WeekSpan;
import otto.nflverse.Passing;
import otto.nflverse.PlayByPlay;
import otto.nflverse.PlayerUsage;
import otto.nflverse.UsageTotals;

@Component
final class QuarterbackFactProvider implements FactProvider {

    @Override
    public List<PlayerFact> about(Subject subject) {
        return switch (subject.position()) {
            case QB -> List.of(his(subject));
            case WR, TE -> List.of(hisQuarterbacks(subject));
            case RB -> List.of();
        };
    }

    private static PlayerFact his(Subject subject) {
        return efficiency(subject, MatchupFactProvider.gsisId(subject),
                List.of(Rate.EPA_PER_DROPBACK, Rate.COMPLETION_OVER_EXPECTED),
                "passing-efficiency", "how efficient he is when he drops back to pass",
                new PlayerFact.Unknown(PlayerFact.Kind.EFFICIENCY, "passingEfficiency",
                        "Otto has no play-by-play dropback stored for him"));
    }

    private static PlayerFact hisQuarterbacks(Subject subject) {
        return efficiency(subject, quarterback(subject), List.of(Rate.EPA_PER_DROPBACK),
                "quarterback-efficiency",
                "how efficient his quarterback is, the one with the most dropbacks in his team's "
                        + "latest game",
                new PlayerFact.Unknown(PlayerFact.Kind.EFFICIENCY, "quarterbackEfficiency",
                        "Otto has no play-by-play dropback stored for his quarterback"));
    }

    private static Optional<String> quarterback(Subject subject) {
        List<PlayByPlay.Dropback> dropbacks = subject.sources().store().playByPlay().stream()
                .flatMap(plays -> plays.dropbacks().stream())
                .filter(play -> play.passerId() != null && play.offense().equals(subject.team()))
                .toList();
        int latestWeek = dropbacks.stream().mapToInt(PlayByPlay.Dropback::week).max().orElse(0);
        return dropbacks.stream()
                .filter(play -> play.week() == latestWeek)
                .collect(Collectors.groupingBy(PlayByPlay.Dropback::passerId,
                        Collectors.counting()))
                .entrySet().stream()
                .max(Map.Entry.<String, Long>comparingByValue()
                        .thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())))
                .map(Map.Entry::getKey);
    }

    private static PlayerFact efficiency(Subject subject, Optional<String> quarterback,
            List<Rate> rates, String fact, String about, PlayerFact.Unknown gap) {
        Optional<PlayerUsage> usage = subject.sources().usage();
        if (quarterback.isEmpty() || usage.isEmpty()) {
            return gap;
        }
        List<PlayerUsage.Game> games = usage.get().games(quarterback.get());
        UsageTotals.Part<Passing> season = UsageTotals.of(games).passing();
        if (season.value() == null || season.value().dropbacks() == 0) {
            return gap;
        }
        Optional<WeekSpan> recentWeeks = subject.sources().recentWeeks();
        Optional<Passing> recent = recentWeeks.map(span -> UsageTotals.of(games.stream()
                .filter(game -> span.contains(game.week())).toList()).passing().value());
        Map<String, String> facts = new LinkedHashMap<>();
        for (Rate rate : rates) {
            facts.put(rate.fact, rate.describe(season.value()));
            rank(subject, rate.stat, quarterback.get())
                    .ifPresent(rank -> facts.put(rate.fact + "Rank", rank));
            recent.ifPresent(passing ->
                    facts.put(rate.fact + "LastFourWeeks", rate.describe(passing)));
        }
        facts.put("weeks", UsageFactProvider.weeks(usage.get().season(),
                usage.get().priorSeasonFinal(), season));
        recentWeeks.ifPresent(span -> facts.put("lastFourWeeks",
                "weeks %d to %d".formatted(span.first(), span.last())));
        return UsageFactProvider.known(PlayerFact.Kind.EFFICIENCY, fact, subject,
                PlayerStat.EPA_PER_DROPBACK.feeds(), about, facts);
    }

    private static Optional<String> rank(Subject subject, PlayerStat stat, String gsisId) {
        return subject.sources().rankings().players(stat, Position.QB).map(ranking ->
                ranking.placement(gsisId)
                        .map(placement -> "%s %s".formatted(Ordinal.of(placement.rank()),
                                ranking.population().describe()))
                        .orElseGet(() -> "none: a rank needs at least %d %s".formatted(
                                ranking.population().minimumSample(), stat.sampleUnit())));
    }

    private enum Rate {

        EPA_PER_DROPBACK("epaPerDropback", PlayerStat.EPA_PER_DROPBACK, "%.2f expected points",
                Passing::epaPerDropback, Passing::dropbacks),

        COMPLETION_OVER_EXPECTED("completionPercentageOverExpected",
                PlayerStat.COMPLETION_OVER_EXPECTED, "%.1f percentage points",
                Passing::completionPercentageOverExpected, Passing::ratedThrows);

        private final String fact;
        private final PlayerStat stat;
        private final String format;
        private final Function<Passing, OptionalDouble> value;
        private final ToIntFunction<Passing> sample;

        Rate(String fact, PlayerStat stat, String format,
                Function<Passing, OptionalDouble> value, ToIntFunction<Passing> sample) {
            this.fact = fact;
            this.stat = stat;
            this.format = format;
            this.value = value;
            this.sample = sample;
        }

        String describe(Passing passing) {
            OptionalDouble measured = value.apply(passing);
            return measured.isEmpty() ? "unknown: he has no %s to measure".formatted(
                    stat.sampleUnit())
                    : "%s on %s".formatted(
                            String.format(Locale.ROOT, format, measured.getAsDouble()),
                            RankWords.count(sample.applyAsInt(passing), stat.sampleUnit()));
        }
    }
}
