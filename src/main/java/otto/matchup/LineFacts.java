package otto.matchup;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

import otto.nflverse.FeedId;

/**
 * Writes what the line of scrimmage means for one player, one compact fact per
 * figure. A quarterback gets the pass-rush figures and a running back the
 * run-blocking ones. None of it comes from Pro Football Reference.
 */
final class LineFacts {

    static final List<FeedId> FEEDS = List.of(FeedId.FTN_CHARTING, FeedId.PLAY_BY_PLAY);

    private static final String RANK_MEANING = "rankMeaning";

    private final MatchupSources sources;
    private final Position position;

    LineFacts(MatchupSources sources, Position position) {
        this.sources = sources;
        this.position = position;
    }

    /** Returns how the team's own line plays; empty for a position it says nothing about. */
    Map<String, String> offensiveLine(String team) {
        Map<String, String> facts = new LinkedHashMap<>();
        switch (position) {
            case QB -> {
                rank(facts, "sacked", TeamStat.SACK_RATE_ALLOWED, team);
                rank(facts, "hitOrSacked", TeamStat.HIT_OR_SACK_RATE_ALLOWED, team);
                if (!facts.isEmpty()) {
                    againstFourRushers(facts, team);
                }
            }
            case RB -> {
                rank(facts, "runsStuffed", TeamStat.STUFF_RATE_ALLOWED, team);
                rank(facts, "lineYardsPerCarry", TeamStat.LINE_YARDS, team);
            }
            case WR, TE -> { }
        }
        return described(facts, "team", team, TeamStat.LINE_YARDS);
    }

    /** Returns how the defense's front plays; empty for a position it says nothing about. */
    Map<String, String> defensiveFront(String defense) {
        Map<String, String> facts = new LinkedHashMap<>();
        switch (position) {
            case QB -> {
                rank(facts, "sacks", TeamStat.SACK_RATE, defense);
                rank(facts, "hitsOrSacks", TeamStat.HIT_OR_SACK_RATE, defense);
                if (!facts.isEmpty()) {
                    passRushers(facts, defense);
                    latelyBlitzed(facts, defense);
                }
            }
            case RB -> {
                rank(facts, "runsStuffed", TeamStat.STUFF_RATE, defense);
                rank(facts, "lineYardsAllowedPerCarry", TeamStat.LINE_YARDS_ALLOWED, defense);
                rank(facts, "runsWith8OrMoreInTheBox", TeamStat.LOADED_BOX_RATE, defense);
            }
            case WR, TE -> { }
        }
        return described(facts, "defense", defense, TeamStat.STUFF_RATE);
    }

    private Map<String, String> described(Map<String, String> figures, String subject,
            String team, TeamStat sameSide) {
        if (figures.isEmpty()) {
            return Map.of();
        }
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put(subject, team);
        facts.putAll(figures);
        facts.put(RANK_MEANING, sameSide.side() == TeamStat.Side.OFFENSE
                ? "1st is the best line, the last the worst"
                : "1st is the toughest defense to face, the last the easiest");
        sources.rankings().teams(sameSide)
                .ifPresent(ranking -> facts.put("weeks", RankWords.weeks(ranking.weeks())));
        return facts;
    }

    private void rank(Map<String, String> facts, String name, TeamStat stat, String team) {
        sources.rankings().teams(stat).ifPresent(ranking -> ranking.placement(team)
                .ifPresent(placement -> facts.put(name, RankWords.standing(ranking, placement)
                        + sources.recentWeeks()
                                .flatMap(weeks -> lately(stat, team, weeks))
                                .orElse(""))));
    }

    private Optional<String> lately(TeamStat stat, String team, WeekSpan weeks) {
        OptionalDouble value = sources.plays(weeks)
                .map(plays -> plays.side(stat.side()).get(team))
                .map(stat::value).orElse(OptionalDouble.empty());
        return value.isEmpty() ? Optional.empty()
                : Optional.of(" (%s: %s)".formatted(RankWords.weeks(weeks),
                        RankWords.value(stat, value.getAsDouble())));
    }

    private void againstFourRushers(Map<String, String> facts, String team) {
        sources.plays(WeekSpan.SEASON).ifPresent(plays -> {
            Rate theirs = plays.offenses().get(team).hitOrSackedByFourOrFewer();
            if (theirs.of() > 0) {
                facts.put("hitOrSackedByFourRushersOrFewer", "%s, league %s".formatted(
                        RankWords.rate(theirs, "dropbacks"), RankWords.percent(
                                plays.league().hitOrSackedByFourOrFewer().value().orElseThrow())));
            }
        });
    }

    private void passRushers(Map<String, String> facts, String defense) {
        sources.plays(WeekSpan.SEASON).ifPresent(plays -> plays.defenses().get(defense)
                .passRushers().ifPresent(rushers -> facts.put("passRushersPerDropback",
                        String.format(Locale.ROOT, "%.1f, league %.1f", rushers,
                                plays.league().passRushers().orElseThrow()))));
    }

    private void latelyBlitzed(Map<String, String> facts, String defense) {
        sources.recentWeeks().ifPresent(weeks -> sources.blitzRates(weeks)
                .flatMap(rates -> rates.defense(defense))
                .ifPresent(blitz -> facts.put("recentBlitzRate", "%s: %s".formatted(
                        RankWords.weeks(weeks), RankWords.rate(
                                new Rate(blitz.blitzedDropbacks(), blitz.dropbacks()),
                                "dropbacks")))));
    }
}
