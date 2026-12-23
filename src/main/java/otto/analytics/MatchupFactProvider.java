package otto.analytics;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import otto.advice.EvidenceItem;
import otto.matchup.DefenseStat;
import otto.matchup.MatchupFacts.Topic;
import otto.matchup.PlayerStat;
import otto.matchup.Position;
import otto.matchup.RankedStat;
import otto.nflverse.UsageTotals;

@Component
final class MatchupFactProvider implements FactProvider {

    private static final String UNMATCHED = "Otto can't match him to nflverse's player ids";

    private static final String NO_TEAM = "he has no NFL team";

    @Override
    public List<PlayerFact> about(Subject subject) {
        List<PlayerFact> facts = new ArrayList<>();
        facts.addAll(usage(subject));
        facts.addAll(efficiency(subject));
        facts.addAll(nextGen(subject));
        facts.addAll(matchup(subject));
        facts.addAll(on(subject, Topic.REST_OF_SEASON,
                new PlayerFact.Unknown(PlayerFact.Kind.SCHEDULE, subject.team() == null ? NO_TEAM
                        : "Otto can't rate his team's remaining schedule")));
        return facts;
    }

    private static List<PlayerFact> usage(Subject subject) {
        List<PlayerStat> stats = new ArrayList<>(subject.position().playerStats());
        stats.removeIf(PlayerAnalytics::fromProFootballReference);
        if (subject.position() != Position.QB) {
            stats.add(PlayerStat.SNAP_SHARE);
        }
        List<PlayerFact> facts = new ArrayList<>(stats.isEmpty()
                ? List.of(new PlayerFact.Unknown(PlayerFact.Kind.USAGE, "usageRanks",
                        "Otto ranks %s on no usage stat".formatted(subject.position().plural())))
                : ranksThenOneGap(subject, PlayerFact.Kind.USAGE, "usageRanks", "his", stats));
        if (subject.position() != Position.QB) {
            facts.addAll(weeksLeftOut(subject));
            facts.addAll(on(subject, Topic.TARGETS_AGAINST_THE_BLITZ,
                    new PlayerFact.Unknown(PlayerFact.Kind.USAGE, "targetsWhenBlitzed",
                            subject.team() == null ? NO_TEAM
                                    : unmatchedOr(subject, "no stored charting has him targeted "
                                            + "when his team was blitzed"))));
            facts.addAll(on(subject, Topic.LAST_SEASON_DROPBACKS,
                    new PlayerFact.Unknown(PlayerFact.Kind.USAGE, "lastSeasonDropbackShare",
                            unmatchedOr(subject, "no stored source has him on the field for a "
                                    + "dropback last season"))));
        }
        return facts;
    }

    private static List<PlayerFact> weeksLeftOut(Subject subject) {
        List<PlayerFact> gaps = new ArrayList<>();
        gsisId(subject)
                .flatMap(gsisId -> subject.sources().usage().map(usage -> usage.games(gsisId)))
                .map(UsageTotals::of)
                .ifPresent(totals -> {
                    weeksLeftOut("snapShareWeeksLeftOut", "snap counts", totals.snaps())
                            .ifPresent(gaps::add);
                    weeksLeftOut("targetAndCarryShareWeeksLeftOut", "targets or carries",
                            totals.volume()).ifPresent(gaps::add);
                });
        return gaps;
    }

    private static Optional<PlayerFact> weeksLeftOut(String gapName, String what,
            UsageTotals.Part<?> part) {
        if (part.counted().isEmpty() || part.missing().isEmpty()) {
            return Optional.empty();
        }
        String weeks = part.missing().stream().map(String::valueOf)
                .collect(Collectors.joining(", "));
        return Optional.of(new PlayerFact.Unknown(PlayerFact.Kind.USAGE, gapName,
                "Otto has no %s for him in week%s %s".formatted(what,
                        part.missing().size() == 1 ? "" : "s", weeks)));
    }

    private static List<PlayerFact> efficiency(Subject subject) {
        return switch (subject.position()) {
            case QB -> List.of();
            case RB -> ranksThenOneGap(subject, PlayerFact.Kind.EFFICIENCY, "efficiency", "his",
                    List.of(PlayerStat.YARDS_PER_CARRY, PlayerStat.YARDS_PER_TARGET));
            case WR, TE -> ranksThenOneGap(subject, PlayerFact.Kind.EFFICIENCY, "efficiency", "his",
                    List.of(PlayerStat.YARDS_PER_TARGET));
        };
    }

    private static List<PlayerFact> nextGen(Subject subject) {
        return on(subject, Topic.NEXT_GEN,
                new PlayerFact.Unknown(PlayerFact.Kind.NEXT_GEN, nextGenGap(subject))).stream()
                .map(MatchupFactProvider::withBlanksExplained)
                .toList();
    }

    private static String nextGenGap(Subject subject) {
        return subject.sources().store().nextGenStats(subject.position().nextGenKind())
                .map(board -> board.seasonTotals().stream()
                        .noneMatch(line -> line.season().equals(board.season()))
                                ? "Next Gen Stats has no totals for this season yet"
                                : unmatchedOr(subject, "Next Gen Stats lists only players who "
                                        + "clear its qualifying minimum, and he isn't listed"))
                .orElse("Otto has no Next Gen Stats stored");
    }

    private static List<PlayerFact> matchup(Subject subject) {
        if (subject.team() == null) {
            return List.of(new PlayerFact.Unknown(PlayerFact.Kind.MATCHUP, NO_TEAM));
        }
        List<PlayerFact> facts = new ArrayList<>(on(subject, Topic.OPPONENT,
                new PlayerFact.Unknown(PlayerFact.Kind.MATCHUP,
                        "Otto can't see who his team plays this week")));
        Optional<String> opponent = subject.matchups().opponent(subject.team());
        if (opponent.isEmpty()) {
            return facts;
        }
        String defense = opponent.get();
        facts.addAll(ranksThenOneGap(subject, PlayerFact.Kind.MATCHUP, "defenseRanks",
                defense + "'s",
                Arrays.stream(DefenseStat.values())
                        .filter(stat -> stat.positions().contains(subject.position()))
                        .filter(stat -> !PlayerAnalytics.fromProFootballReference(stat))
                        .toList()));
        facts.addAll(on(subject, Topic.DEFENSIVE_STARTERS,
                new PlayerFact.Unknown(PlayerFact.Kind.MATCHUP, "defensiveStarters",
                        "Otto can't see which of %s's defensive starters are out"
                                .formatted(defense))));
        if (subject.position() != Position.RB) {
            facts.addAll(on(subject, Topic.LAST_SEASON_COVERAGE,
                    new PlayerFact.Unknown(PlayerFact.Kind.MATCHUP, "lastSeasonCoverage",
                            "no stored source has how %s covered last season"
                                    .formatted(defense))));
        }
        return facts;
    }

    private static List<PlayerFact> ranksThenOneGap(Subject subject, PlayerFact.Kind kind,
            String gapName, String whose, List<? extends RankedStat> stats) {
        List<PlayerFact> facts = new ArrayList<>();
        List<String> unranked = new ArrayList<>();
        for (RankedStat stat : stats) {
            subject.matchups().rank(subject.playerId(), subject.name(),
                            subject.position().name(), subject.team(), stat)
                    .ifPresentOrElse(item -> facts.add(new PlayerFact.Known(kind, item)),
                            () -> unranked.add(stat.label()));
        }
        if (!unranked.isEmpty()) {
            String reason = "Otto can't rank %s %s from the stats it has stored".formatted(whose,
                    String.join(" or ", unranked));
            facts.add(new PlayerFact.Unknown(kind, gapName,
                    stats.getFirst() instanceof PlayerStat ? unmatchedOr(subject, reason)
                            : reason));
        }
        return facts;
    }

    private static List<PlayerFact> on(Subject subject, Topic topic, PlayerFact.Unknown gap) {
        List<EvidenceItem> items = subject.matchups().about(subject.playerId(), subject.name(),
                subject.position().name(), subject.team(), topic);
        return items.isEmpty() ? List.of(gap)
                : items.stream().<PlayerFact>map(item -> new PlayerFact.Known(gap.kind(), item))
                        .toList();
    }

    private static String unmatchedOr(Subject subject, String whenMatched) {
        return gsisId(subject).isPresent() ? whenMatched : UNMATCHED;
    }

    private static Optional<String> gsisId(Subject subject) {
        return subject.sources().store().playerIds()
                .flatMap(ids -> ids.gsisFor(subject.playerId()));
    }

    private static PlayerFact withBlanksExplained(PlayerFact fact) {
        if (!(fact instanceof PlayerFact.Known(PlayerFact.Kind kind, EvidenceItem item))) {
            return fact;
        }
        Map<String, String> facts = new LinkedHashMap<>(item.facts());
        facts.replaceAll((name, value) -> value.equals("unknown")
                ? "unknown: Next Gen Stats left it blank" : value);
        return new PlayerFact.Known(kind, new EvidenceItem(item.id(), item.source(),
                item.publishedAt(), item.retrievedAt(), item.scoringBasis(), facts));
    }
}
