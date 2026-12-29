package otto.analytics;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.springframework.stereotype.Component;

import otto.matchup.PlayerStat;
import otto.matchup.Position;
import otto.matchup.RankWords;
import otto.nflverse.Situations;
import otto.nflverse.UsageTotals;

@Component
final class SituationFactProvider implements FactProvider {

    @Override
    public List<PlayerFact> about(Subject subject) {
        return List.of(MatchupFactProvider.gsisId(subject)
                .flatMap(gsisId -> SeasonAndRecent.of(subject, gsisId, UsageTotals::situations)
                        .map(figures -> situations(subject, gsisId, figures)))
                .orElseGet(() -> new PlayerFact.Unknown(PlayerFact.Kind.USAGE, "situations",
                        "Otto has no play-by-play detail stored for his games")));
    }

    private static PlayerFact situations(Subject subject, String gsisId,
            SeasonAndRecent<Situations> figures) {
        Map<String, String> facts = new LinkedHashMap<>();
        parts(subject.position()).forEach((fact, part) -> figures.describe(facts, fact,
                counted -> describe(part.apply(counted.value()))));
        if (subject.position() != Position.QB) {
            SeasonAndRecent.describeRank(facts, "thirdDownTargetShare", subject,
                    PlayerStat.THIRD_DOWN_TARGET_SHARE, subject.position(), gsisId);
        }
        if (subject.position() == Position.RB) {
            SeasonAndRecent.describeRank(facts, "goalLineCarries", subject,
                    PlayerStat.INSIDE_FIVE_CARRIES, subject.position(), gsisId);
        }
        facts.put("meaning", "goal-line work is snapped at or inside the 5; the two-minute drill "
                + "is the last 2 minutes of a half or overtime");
        figures.describeWeeks(facts);
        return UsageFactProvider.known(PlayerFact.Kind.USAGE, "situations", subject,
                PlayerStat.INSIDE_FIVE_CARRIES.feeds(),
                "his part of his team's work on third down, in the two-minute drill and near "
                        + "the goal", facts);
    }

    private static Map<String, Function<Situations, Situations.Part>> parts(Position position) {
        Map<String, Function<Situations, Situations.Part>> parts = new LinkedHashMap<>();
        if (position != Position.QB) {
            parts.put("thirdDownTargets", Situations::thirdDownTargets);
            parts.put("twoMinuteTargets", Situations::twoMinuteTargets);
            parts.put("inside10Targets", Situations::insideTenTargets);
        }
        if (position == Position.WR || position == Position.TE) {
            parts.put("goalLineTargets", Situations::insideFiveTargets);
        } else {
            parts.put("inside10Carries", Situations::insideTenCarries);
            parts.put("goalLineCarries", Situations::insideFiveCarries);
        }
        return parts;
    }

    private static String describe(Situations.Part part) {
        return part.team() == 0 ? "none: his team had none"
                : "%d of his team's %d (%s)".formatted(part.his(), part.team(),
                        RankWords.percent((double) part.his() / part.team()));
    }
}
