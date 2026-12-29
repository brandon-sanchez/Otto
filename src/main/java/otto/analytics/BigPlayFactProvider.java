package otto.analytics;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;

import org.springframework.stereotype.Component;

import otto.matchup.PlayerStat;
import otto.matchup.Position;
import otto.matchup.RankWords;
import otto.nflverse.BigPlays;
import otto.nflverse.UsageTotals;

@Component
final class BigPlayFactProvider implements FactProvider {

    @Override
    public List<PlayerFact> about(Subject subject) {
        if (subject.position() == Position.QB) {
            return List.of();
        }
        return List.of(MatchupFactProvider.gsisId(subject)
                .flatMap(gsisId -> SeasonAndRecent.of(subject, gsisId, UsageTotals::bigPlays)
                        .map(figures -> bigPlays(subject, gsisId, figures)))
                .orElseGet(() -> new PlayerFact.Unknown(PlayerFact.Kind.EFFICIENCY, "bigPlays",
                        "Otto has no play-by-play detail stored for his games")));
    }

    private static PlayerFact bigPlays(Subject subject, String gsisId,
            SeasonAndRecent<BigPlays> figures) {
        Map<String, String> facts = new LinkedHashMap<>();
        if (subject.position() != Position.RB) {
            figures.describe(facts, "averageDepthOfTarget", BigPlayFactProvider::depth);
            SeasonAndRecent.describeRank(facts, "averageDepthOfTarget", subject,
                    PlayerStat.AVERAGE_DEPTH_OF_TARGET, subject.position(), gsisId);
        }
        figures.describe(facts, "explosivePlays", BigPlayFactProvider::explosivePlays);
        SeasonAndRecent.describeRank(facts, "explosivePlaysPerGame", subject,
                PlayerStat.EXPLOSIVE_PLAYS_PER_GAME, subject.position(), gsisId);
        facts.put("meaning", "an explosive play is a catch of 20 or more yards or a run of 10 "
                + "or more");
        figures.describeWeeks(facts);
        return UsageFactProvider.known(PlayerFact.Kind.EFFICIENCY, "big-plays", subject,
                PlayerStat.EXPLOSIVE_PLAYS_PER_GAME.feeds(),
                "how far downfield he is targeted and how often he breaks a long gain", facts);
    }

    private static String depth(UsageTotals.Part<BigPlays> part) {
        OptionalDouble depth = part.value().averageDepthOfTarget();
        return depth.isEmpty() ? "unknown: no target of his has a distance"
                : "%s yards on %s".formatted(
                        String.format(Locale.ROOT, "%.1f", depth.getAsDouble()),
                        RankWords.count(part.value().measuredTargets(), "targets"));
    }

    private static String explosivePlays(UsageTotals.Part<BigPlays> part) {
        return "%d in %s".formatted(part.value().explosivePlays(),
                RankWords.count(part.counted().size(), "games"));
    }
}
