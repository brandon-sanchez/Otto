package otto.analytics;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import otto.advice.Ordinal;
import otto.matchup.LeagueRankings;
import otto.matchup.RankWords;
import otto.matchup.Ranking;
import otto.matchup.OffenseStat;
import otto.matchup.WeekSpan;

@Component
final class TeamPassRateFactProvider implements FactProvider {

    private static final OffenseStat STAT = OffenseStat.PASS_RATE_OVER_EXPECTED;

    @Override
    public List<PlayerFact> about(Subject subject) {
        LeagueRankings rankings = subject.sources().rankings();
        return List.of(rankings.teams(STAT, subject.position(), WeekSpan.SEASON)
                .flatMap(season -> season.placement(subject.team())
                        .map(placement -> passRate(subject, season, placement)))
                .orElseGet(() -> new PlayerFact.Unknown(PlayerFact.Kind.USAGE, "teamPassRate",
                        "Otto has no neutral play stored for his team")));
    }

    private static PlayerFact passRate(Subject subject, Ranking season,
            Ranking.Placement placement) {
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("passRateOverExpected", figure(placement));
        facts.put("passRateOverExpectedRank", "%s %s".formatted(Ordinal.of(placement.rank()),
                season.population().describe()));
        facts.put("weeks", RankWords.weeks(season.weeks()));
        Optional<WeekSpan> recentWeeks = subject.sources().recentWeeks();
        recentWeeks.ifPresent(span -> {
            facts.put("passRateOverExpectedLastFourWeeks", subject.sources().rankings()
                    .teams(STAT, subject.position(), span)
                    .flatMap(recent -> recent.placement(subject.team()))
                    .map(TeamPassRateFactProvider::figure)
                    .orElse("unknown: no stored neutral play of his team's in those weeks"));
            facts.put("lastFourWeeks", "weeks %d to %d".formatted(span.first(), span.last()));
        });
        facts.put("meaning", "how much more his team passes than expected; rank 1 is the most "
                + "pass-heavy; " + OffenseStat.NEUTRAL_PLAYS);
        return UsageFactProvider.known(PlayerFact.Kind.USAGE, "team-pass-rate", subject,
                STAT.feeds(), "how pass-heavy his team is", facts);
    }

    private static String figure(Ranking.Placement placement) {
        return "%s on %s".formatted(RankWords.value(STAT, placement.value()),
                RankWords.count(placement.sample(), STAT.sampleUnit()));
    }
}
