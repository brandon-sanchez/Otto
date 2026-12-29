package otto.ask;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.OptionalDouble;
import java.util.stream.Collectors;

import otto.advice.BundlePlayer;
import otto.advice.EvidenceBundle;
import otto.advice.EvidenceItem;
import otto.advice.Ordinal;
import otto.directory.DirectoryPlayer;
import otto.matchup.FormationFacts;
import otto.matchup.MatchupSources;
import otto.matchup.NextGenMetric;
import otto.matchup.PersonnelWords;
import otto.matchup.PlayerStat;
import otto.matchup.Position;
import otto.matchup.RankWords;
import otto.matchup.Ranking;
import otto.nflverse.BigPlays;
import otto.matchup.RouteWords;
import otto.nflverse.FeedId;
import otto.nflverse.NextGenColumn;
import otto.nflverse.NextGenStats;
import otto.nflverse.Passing;
import otto.nflverse.PlayerUsage;
import otto.nflverse.RushingAdvancedStats;
import otto.nflverse.Situations;
import otto.nflverse.UsageTotals;

/**
 * Writes one player's stats over a span as the evidence bundle the model
 * explains them from: his usage, his work by formation, expected points,
 * estimated routes and per-route rates, his part in his team's estimated
 * personnel groupings, the Next Gen and PFR figures his position has, and his
 * season rank at his position on each ranked stat. A stat no stored source
 * holds is written as "unknown" with the reason, never as zero.
 */
final class PlayerStatsEvidence {

    static final int MAX_LENGTH = 600;

    /** The rank fact naming the comparison group and weeks above the rank rows. */
    static final String RANK_HEADER_FACT = "header";

    /** The rank fact holding one rank as the row the answer shows. */
    static final String RANK_LINE_FACT = "line";

    private static final String PREFIX = "stats-";

    private static final String UNKNOWN = "unknown: ";

    private static final String WHAT_OTTO_READS = "snaps and snap share, targets and target "
            + "share, carries and carry share, air yards, air-yards share and WOPR from "
            + "nflverse; red-zone and end-zone looks, average depth of target, plays "
            + "of 10 and 20 or more yards, and third-down, two-minute, inside-10 and inside-5 "
            + "work from the play-by-play; first-read targets and work by formation "
            + "from FTN charting; for quarterbacks, EPA per dropback and completion percentage "
            + "over expected; expected fantasy points from ffopportunity; Otto's own "
            + "estimates of routes, targets per route and yards per route, and of how often his "
            + "team uses each personnel grouping; Next Gen Stats tracking figures; and, for "
            + "running backs, PFR's yards before and after contact and broken tackles";

    private static final String NOT_IN_FREE_DATA = "exact route participation, routes run "
            + "and yards per route run, and who was on the field for each play, which no free "
            + "source Otto reads publishes this season";

    private PlayerStatsEvidence() {
    }

    /**
     * Everything one answer is written from.
     *
     * @param team his team over the span, in Sleeper's codes
     * @param games the games he played in the span, oldest first
     * @param didNotPlay the span's weeks his team played and the weekly
     *        stats list him nowhere
     * @param notPublished the span's weeks nflverse has not published his
     *        team's stats for yet
     * @param notKept the span's weeks Otto can't tell whether he played in,
     *        as {@link PlayerUsage#listsEveryGameOf} explains
     * @param asked what the user asked about, in his words, or null
     * @param rankPositions the comparison group used for usage ranks
     */
    record Subject(DirectoryPlayer player, String gsisId, Position position, String team,
            StatsSpan.Window window, List<PlayerUsage.Game> games, List<Integer> didNotPlay,
            List<Integer> notPublished, List<Integer> notKept, String asked,
            Set<Position> rankPositions) {

        Subject {
            games = List.copyOf(games);
            didNotPlay = List.copyOf(didNotPlay);
            notPublished = List.copyOf(notPublished);
            notKept = List.copyOf(notKept);
            rankPositions = Set.copyOf(rankPositions);
        }

        String id() {
            return player.playerId();
        }

        String name() {
            return player.fullName();
        }
    }

    /**
     * @param leaguePoints what he scored in the league's own scoring, when
     *        the user asked for fantasy points; ffopportunity's full-PPR
     *        points are then left out so they cannot pass for his
     */
    static EvidenceBundle bundle(Subject subject, Optional<EvidenceItem> leaguePoints,
            MatchupSources sources, String season, Instant now) {
        UsageTotals totals = UsageTotals.of(subject.games());
        List<EvidenceItem> items = new ArrayList<>();
        items.add(span(subject, now));
        leaguePoints.ifPresent(items::add);
        items.add(snaps(subject, totals, now));
        items.add(volume(subject, totals, now));
        items.add(airYards(subject, totals, now));
        items.add(looks(subject, totals, now));
        items.add(situations(subject, totals, now));
        items.add(bigPlays(subject, totals, now));
        if (subject.position() != Position.QB) {
            items.add(formations(subject, totals, now));
        }
        items.add(expected(subject, totals, leaguePoints.isEmpty(), now));
        if (subject.position() != Position.QB) {
            items.add(routes(subject, sources, now));
            items.add(personnel(subject, sources, now));
        }
        items.addAll(nextGen(subject, sources, season, now));
        if (subject.position() == Position.QB) {
            items.add(passing(subject, totals, now));
        }
        if (subject.position() == Position.RB) {
            items.add(contact(subject, sources, now));
        }
        items.addAll(ranks(subject, sources, now));
        items.add(item("sources", subject, "what Otto can and cannot see", now, Map.of(
                "statsOttoReads", WHAT_OTTO_READS,
                "notInFreeData", NOT_IN_FREE_DATA)));
        String asked = subject.asked() == null || subject.asked().isBlank() ? ""
                : " He asked about: %s.".formatted(subject.asked().strip());
        String what = leaguePoints.isPresent() ? "fantasy points in the user's league scoring"
                : "stats";
        return new EvidenceBundle("Tell the user %s's %s for %s.%s".formatted(subject.name(),
                what, subject.window().label(), asked), items,
                List.of(new BundlePlayer(subject.id(), subject.name(), Optional.empty())),
                List.of(), true, Optional.empty(), MAX_LENGTH, Optional.empty(), List.of(),
                List.of());
    }

    private static EvidenceItem span(Subject subject, Instant now) {
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("subject", subject.name());
        facts.put("team", subject.team());
        facts.put("weeks", subject.window().label());
        facts.put("gamesPlayed", RankWords.count(subject.games().size(), "games"));
        if (!subject.didNotPlay().isEmpty()) {
            facts.put("didNotPlay", "the weekly stats list him in no game in " + weeks(
                    subject.didNotPlay()));
        }
        if (!subject.notPublished().isEmpty()) {
            facts.put("notPublishedYet", "nflverse has not published %s's stats for %s yet"
                    .formatted(subject.team(), weeks(subject.notPublished())));
        }
        if (!subject.notKept().isEmpty()) {
            facts.put("noStatsStored", "Otto has no stats of his for %s, which doesn't mean he "
                    .formatted(weeks(subject.notKept())) + "sat out");
        }
        return item("span", subject, "the games these stats cover", now, facts);
    }

    private static EvidenceItem snaps(Subject subject, UsageTotals totals, Instant now) {
        Map<String, String> facts = new LinkedHashMap<>();
        UsageTotals.Part<UsageTotals.Snaps> part = totals.snaps();
        if (part.value() == null) {
            facts.put("snaps", unknown("nflverse's snap-count file", subject, part));
            facts.put("snapShare", unknown("nflverse's snap-count file", subject, part));
        } else {
            facts.put("offensiveSnaps", String.valueOf(part.value().snaps()));
            facts.put(single(subject) ? "snapShare" : "averageSnapShare",
                    RankWords.percent(part.value().meanShare()));
            if (!single(subject)) {
                facts.put("snapShareByWeek", subject.games().stream()
                        .filter(game -> game.snaps() != null)
                        .map(game -> "week %d %s".formatted(game.week(),
                                RankWords.percent(game.snaps().share())))
                        .collect(Collectors.joining(", ")));
            }
            missingWeeks(facts, part);
        }
        return item("snaps", subject, "his share of his team's offensive snaps", now, facts);
    }

    private static EvidenceItem volume(Subject subject, UsageTotals totals, Instant now) {
        Map<String, String> facts = new LinkedHashMap<>();
        UsageTotals.Part<UsageTotals.Volume> part = totals.volume();
        if (part.value() == null) {
            facts.put("targets", unknown("nflverse's weekly stats file", subject, part));
            facts.put("carries", unknown("nflverse's weekly stats file", subject, part));
        } else {
            UsageTotals.Volume volume = part.value();
            facts.put("targets", "%d of %s's %d".formatted(volume.targets(), subject.team(),
                    volume.teamTargets()));
            facts.put("targetShare", share(volume.targets(), volume.teamTargets()));
            if (runs(subject) || volume.carries() > 0) {
                facts.put("carries", "%d of %s's %d".formatted(volume.carries(), subject.team(),
                        volume.teamCarries()));
                facts.put("carryShare", share(volume.carries(), volume.teamCarries()));
            }
            missingWeeks(facts, part);
        }
        return item("volume", subject, "his targets and carries against his team's", now,
                facts);
    }

    private static EvidenceItem airYards(Subject subject, UsageTotals totals, Instant now) {
        Map<String, String> facts = new LinkedHashMap<>();
        UsageTotals.Part<UsageTotals.Looks> looks = totals.looks();
        facts.put("airYards", looks.value() == null
                ? unknown("the play-by-play", subject, looks)
                : String.valueOf(looks.value().airYards()));
        UsageTotals.Part<BigPlays> bigPlays = totals.bigPlays();
        facts.put("averageDepthOfTarget", bigPlays.value() == null
                ? unknown("the play-by-play", subject, bigPlays)
                : decimalOr(bigPlays.value().averageDepthOfTarget(), 1,
                        "no target of his has a distance in " + subject.window().label()));
        String averaged = single(subject) ? "" : "average of his weekly ";
        facts.put(single(subject) ? "airYardsShare" : "averageAirYardsShare",
                percentOr(totals.airYardsShare().value(), "nflverse's weekly stats give no "
                        + "air-yards share for him over " + subject.window().label()));
        facts.put(single(subject) ? "wopr" : "averageWopr", decimalOr(totals.wopr().value(), 2,
                "nflverse's weekly stats give no WOPR for him over "
                        + subject.window().label()));
        facts.put("meaning", ("air yards are how far his targets travelled past the line; the "
                + "share and WOPR are the %snflverse figures, WOPR being 1.5 times target share "
                + "plus 0.7 times air-yards share").formatted(averaged));
        return item("air-yards", subject, "how far downfield he is targeted", now, facts);
    }

    private static EvidenceItem looks(Subject subject, UsageTotals totals, Instant now) {
        Map<String, String> facts = new LinkedHashMap<>();
        UsageTotals.Part<UsageTotals.Looks> part = totals.looks();
        if (part.value() == null) {
            String unknown = unknown("the play-by-play", subject, part);
            facts.put("redZoneTargets", unknown);
            facts.put("endZoneTargets", unknown);
        } else {
            facts.put("redZoneTargets", String.valueOf(part.value().redZoneTargets()));
            facts.put("endZoneTargets", String.valueOf(part.value().endZoneTargets()));
            if (runs(subject) || part.value().redZoneCarries() > 0) {
                facts.put("redZoneCarries", String.valueOf(part.value().redZoneCarries()));
            }
            missingWeeks(facts, part);
        }
        UsageTotals.Part<Integer> reads = totals.firstReads();
        facts.put("firstReadTargets", reads.value() == null
                ? unknown("FTN's charting", subject, reads)
                : String.valueOf(reads.value()));
        if (reads.value() != null && !reads.missing().isEmpty()) {
            facts.put("firstReadsMissing", "FTN has not charted " + weeks(reads.missing()));
        }
        facts.put("meaning", "red-zone looks come at or inside the opponent's 20; an end-zone "
                + "target is thrown at least as far as the goal line; a first-read target is "
                + "one FTN charted as the quarterback's first read");
        return item("looks", subject, "where his work comes", now, facts);
    }

    private static EvidenceItem situations(Subject subject, UsageTotals totals, Instant now) {
        Map<String, String> facts = new LinkedHashMap<>();
        UsageTotals.Part<Situations> part = totals.situations();
        if (part.value() == null) {
            facts.put("situations", unknown("the play-by-play", subject, part));
        } else {
            Situations work = part.value();
            facts.put("thirdDownTargets", ofTeam(subject, work.thirdDownTargets()));
            facts.put("twoMinuteTargets", ofTeam(subject, work.twoMinuteTargets()));
            facts.put("inside10Targets", ofTeam(subject, work.insideTenTargets()));
            facts.put("goalLineTargets", ofTeam(subject, work.insideFiveTargets()));
            if (runs(subject) || work.insideTenCarries().his() > 0) {
                facts.put("inside10Carries", ofTeam(subject, work.insideTenCarries()));
                facts.put("goalLineCarries", ofTeam(subject, work.insideFiveCarries()));
            }
            missingWeeks(facts, part);
        }
        facts.put("meaning", "goal-line work is snapped at or inside the opponent's 5; the "
                + "two-minute drill is the last 2 minutes of either half or of overtime");
        return item("situations", subject, "his part of his team's work on third down, in the "
                + "two-minute drill and near the goal", now, facts);
    }

    private static String ofTeam(Subject subject, Situations.Part part) {
        return part.team() == 0 ? "none: %s had none".formatted(subject.team())
                : "%d of %s's %d (%s)".formatted(part.his(), subject.team(), part.team(),
                        share(part.his(), part.team()));
    }

    private static EvidenceItem bigPlays(Subject subject, UsageTotals totals, Instant now) {
        Map<String, String> facts = new LinkedHashMap<>();
        UsageTotals.Part<BigPlays> part = totals.bigPlays();
        if (part.value() == null) {
            facts.put("explosivePlays", unknown("the play-by-play", subject, part));
        } else {
            BigPlays plays = part.value();
            int games = part.counted().size();
            facts.put("explosivePlays", "%d in %s".formatted(plays.explosivePlays(),
                    RankWords.count(games, "games")));
            facts.put("explosivePlaysPerGame",
                    decimal((double) plays.explosivePlays() / games, 2));
            facts.put("catchesOf20OrMoreYards", String.valueOf(plays.longReceptions()));
            if (runs(subject) || plays.explosiveRuns() > 0) {
                facts.put("runsOf10OrMoreYards", String.valueOf(plays.explosiveRuns()));
                facts.put("runsOf20OrMoreYards", String.valueOf(plays.longRuns()));
            }
            missingWeeks(facts, part);
        }
        facts.put("meaning", "an explosive play is a catch of 20 or more yards or a run of 10 "
                + "or more");
        return item("big-plays", subject, "his long gains", now, facts);
    }

    private static EvidenceItem formations(Subject subject, UsageTotals totals, Instant now) {
        UsageTotals.Part<PlayerUsage.Formations> part = totals.formations();
        if (part.value() == null) {
            return item("formations", subject, "his work by how the play looked", now,
                    Map.of("formations", unknown("FTN's charting", subject, part)));
        }
        Map<String, String> facts = FormationFacts.of(part.value(), subject.position());
        missingWeeks(facts, part);
        return item("formations", subject, "his work by how the play looked, from FTN's charting",
                now, facts);
    }

    private static EvidenceItem routes(Subject subject, MatchupSources sources, Instant now) {
        return item("routes", subject, "Otto's estimate of the routes he ran", now,
                sources.routes()
                        .map(routes -> RouteWords.facts(routes.over(subject.gsisId(),
                                subject.position(), subject.games())))
                        .orElse(Map.of("estimatedRoutes",
                                UNKNOWN + "nflverse's weekly stats are not stored")));
    }

    private static EvidenceItem personnel(Subject subject, MatchupSources sources, Instant now) {
        return item("personnel", subject, "Otto's estimate of his team's personnel groupings",
                now, sources.personnel()
                        .map(personnel -> PersonnelWords.facts(personnel.over(subject.team(),
                                subject.position(), sources.usage().orElseThrow()
                                        .games(subject.gsisId()))))
                        .orElse(Map.of(PersonnelWords.UNKNOWN_FACT,
                                UNKNOWN + "nflverse's snap counts are not stored")));
    }

    private static EvidenceItem expected(Subject subject, UsageTotals totals, boolean withFullPprPoints,
            Instant now) {
        Map<String, String> facts = new LinkedHashMap<>();
        UsageTotals.Part<UsageTotals.Expected> part = totals.expected();
        if (part.value() == null) {
            String unknown = unknown("ffopportunity", subject, part);
            facts.put("fantasyPoints", unknown);
            facts.put("expectedFantasyPoints", unknown);
        } else {
            double points = part.value().points();
            double expected = part.value().expectedPoints();
            facts.put("fantasyPoints", decimal(points, 1));
            facts.put("expectedFantasyPoints", decimal(expected, 1));
            facts.put("difference", "%s %s than expected".formatted(
                    decimal(Math.abs(points - expected), 1), points >= expected ? "more"
                            : "fewer"));
            missingWeeks(facts, part);
        }
        if (!withFullPprPoints) {
            facts.remove("fantasyPoints");
            facts.remove("difference");
        }
        facts.put("scoring", "full PPR as ffopportunity scores it, which may differ from his "
                + "league's scoring");
        return item("expected", subject, "what he scored against what his opportunities were "
                + "worth", now, facts);
    }

    private static List<EvidenceItem> nextGen(Subject subject, MatchupSources sources,
            String season, Instant now) {
        NextGenStats.Kind kind = subject.position().nextGenKind();
        Optional<NextGenStats> board = sources.store().nextGenStats(kind);
        String notListed = "Next Gen Stats lists only players who clear the NFL's qualifying "
                + "minimum, and it did not list %s for ".formatted(subject.name());
        if (board.isEmpty()) {
            return List.of(item("next-gen", subject, "his Next Gen Stats tracking figures", now,
                    Map.of("nextGenStats", UNKNOWN + "Otto has no Next Gen Stats stored")));
        }
        String gsisId = subject.gsisId();
        return switch (subject.window().reach()) {
            case WEEK -> {
                int week = subject.window().weeks().getFirst();
                yield List.of(nextGenItem("next-gen", subject, kind,
                        weekLine(board.get(), gsisId, season, week),
                        notListed + subject.window().label(), board.get(), now));
            }
            case SEASON -> List.of(nextGenItem("next-gen", subject, kind,
                    board.get().seasonTotals().stream()
                            .filter(line -> line.season().equals(season)
                                    && line.gsisId().equals(gsisId))
                            .findFirst(),
                    notListed + subject.window().label(), board.get(), now));
            case RECENT -> subject.games().stream()
                    .map(game -> nextGenItem("next-gen-week" + game.week(), subject, kind,
                            weekLine(board.get(), gsisId, season, game.week()),
                            notListed + "week " + game.week(), board.get(), now))
                    .toList();
        };
    }

    private static Optional<NextGenStats.Line> weekLine(NextGenStats board, String gsisId,
            String season, int week) {
        return board.week(season, week).stream()
                .filter(line -> line.gsisId().equals(gsisId))
                .findFirst();
    }

    private static EvidenceItem nextGenItem(String fact, Subject subject, NextGenStats.Kind kind,
            Optional<NextGenStats.Line> line, String notListed, NextGenStats board,
            Instant now) {
        Map<String, String> facts = new LinkedHashMap<>();
        if (line.isEmpty()) {
            facts.put("nextGenStats", UNKNOWN + notListed);
        } else {
            Map<NextGenColumn, Double> metrics = line.get().metrics();
            NextGenMetric.of(kind).forEach(metric -> facts.put(metric.label(),
                    metrics.containsKey(metric.column())
                            ? decimal(metrics.get(metric.column()), 1)
                            : UNKNOWN + "Next Gen Stats left it blank"));
            NextGenMetric.Sample sample = NextGenMetric.Sample.of(kind);
            facts.put("sample", metrics.containsKey(sample.column())
                    ? RankWords.count((int) Math.round(metrics.get(sample.column())),
                            sample.unit())
                    : UNKNOWN + "Next Gen Stats left it blank");
            facts.put("weeks", line.get().week() == 0 ? "%s season to date".formatted(
                    line.get().season()) : "week %d of %s".formatted(line.get().week(),
                    line.get().season()));
        }
        facts.put("population", "Next Gen Stats ranks nobody here; it lists only players who "
                + "clear its qualifying minimum");
        return new EvidenceItem(PREFIX + fact + "-" + subject.id(), "nflverse:nextgen_stats",
                Optional.of(board.assetUpdatedAt()), now, "his Next Gen Stats tracking figures",
                facts);
    }

    private static EvidenceItem passing(Subject subject, UsageTotals totals, Instant now) {
        Map<String, String> facts = new LinkedHashMap<>();
        UsageTotals.Part<Passing> part = totals.passing();
        if (part.value() == null) {
            String unknown = unknown("the play-by-play", subject, part);
            facts.put("epaPerDropback", unknown);
            facts.put("completionPercentageOverExpected", unknown);
        } else {
            Passing passing = part.value();
            facts.put("epaPerDropback", decimalOr(passing.epaPerDropback(), 2,
                    "the play-by-play gives him no dropback in " + subject.window().label()));
            facts.put("dropbacks", String.valueOf(passing.dropbacks()));
            facts.put("completionPercentageOverExpected", decimalOr(
                    passing.completionPercentageOverExpected(), 1,
                    "the play-by-play rates none of his throws in " + subject.window().label()));
            facts.put("ratedThrows", String.valueOf(passing.ratedThrows()));
            missingWeeks(facts, part);
        }
        facts.put("meaning", "EPA is the expected points a play added, over pass attempts, sacks "
                + "and scrambles; completion percentage over expected is in percentage points, "
                + "and leaves out throwaways");
        return item("passing", subject, "how efficient he is when he drops back, from "
                + "nflverse's play-by-play", now, facts);
    }

    private static EvidenceItem contact(Subject subject, MatchupSources sources, Instant now) {
        List<Integer> weeks = subject.window().weeks();
        List<RushingAdvancedStats.RushLine> lines = sources.rushingContact().runner(subject.id())
                .stream()
                .filter(line -> weeks.contains(line.week()))
                .toList();
        int carries = lines.stream().mapToInt(RushingAdvancedStats.RushLine::carries).sum();
        Map<String, String> facts = new LinkedHashMap<>();
        if (carries == 0) {
            facts.put("yardsBeforeContactPerCarry", UNKNOWN + "PFR lists no carry for him in "
                    + subject.window().label());
        } else {
            facts.put("yardsBeforeContactPerCarry", decimal((double) lines.stream()
                    .mapToInt(RushingAdvancedStats.RushLine::yardsBeforeContact).sum()
                    / carries, 1));
            facts.put("yardsAfterContactPerCarry", decimal((double) lines.stream()
                    .mapToInt(RushingAdvancedStats.RushLine::yardsAfterContact).sum()
                    / carries, 1));
            facts.put("brokenTackles", String.valueOf(lines.stream()
                    .mapToInt(RushingAdvancedStats.RushLine::brokenTackles).sum()));
            facts.put("sample", RankWords.count(carries, "carries"));
        }
        return new EvidenceItem(PREFIX + "contact-" + subject.id(),
                PlayerStat.YARDS_BEFORE_CONTACT_PER_CARRY.source(),
                sources.store().newestPublished(List.of(FeedId.RUSHING_ADVANCED_STATS)), now,
                "what he makes before and after first contact, from PFR", facts);
    }

    /**
     * Returns his season ranks, the ones that say most about his fantasy
     * role first: {@link RankRows} shows the leading rows when the model
     * names none.
     */
    private static List<EvidenceItem> ranks(Subject subject, MatchupSources sources,
            Instant now) {
        Set<PlayerStat> stats = new LinkedHashSet<>(subject.position() == Position.RB
                ? List.of(PlayerStat.CARRIES_PER_GAME, PlayerStat.CARRY_SHARE,
                        PlayerStat.SNAP_SHARE)
                : List.of(PlayerStat.SNAP_SHARE));
        stats.addAll(subject.position().playerStats());
        stats.addAll(switch (subject.position()) {
            case QB -> List.of(PlayerStat.EPA_PER_DROPBACK, PlayerStat.COMPLETION_OVER_EXPECTED);
            case RB -> List.of(PlayerStat.INSIDE_FIVE_CARRIES,
                    PlayerStat.THIRD_DOWN_TARGET_SHARE, PlayerStat.EXPLOSIVE_PLAYS_PER_GAME);
            case WR, TE -> List.of(PlayerStat.THIRD_DOWN_TARGET_SHARE,
                    PlayerStat.AVERAGE_DEPTH_OF_TARGET,
                    PlayerStat.EXPLOSIVE_PLAYS_PER_GAME);
        });
        return stats.stream()
                .flatMap(stat -> sources.rankings().players(stat, subject.rankPositions())
                        .map(ranking -> rankItem(subject, ranking, now)).stream())
                .toList();
    }

    private static EvidenceItem rankItem(Subject subject, Ranking ranking, Instant now) {
        String group = RankWords.group(subject.rankPositions());
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("subject", subject.name());
        facts.put("stat", RankWords.stat(ranking.stat(), subject.position()) + ", season to date");
        facts.put("weeks", RankWords.weeks(ranking.weeks()));
        Optional<Ranking.Placement> placement = ranking.placement(subject.gsisId());
        if (placement.isPresent()) {
            facts.put("value", RankWords.value(ranking.stat(), placement.get().value()));
            facts.put(Ordinal.RANK_FACT, Ordinal.of(placement.get().rank()));
            facts.put(Ordinal.FROM_BOTTOM_FACT,
                    Ordinal.fromBottom(placement.get().rankFromBottom()));
            facts.put("population", ranking.population().describe());
            facts.put("rankMeaning", RankWords.rankMeaning(ranking.stat(), subject.position()));
            facts.put("sample", RankWords.count(placement.get().sample(),
                    ranking.stat().sampleUnit()));
            PlayerStat stat = (PlayerStat) ranking.stat();
            facts.put("quoted", RankWords.placed(stat, placement.get()));
            facts.put(RANK_HEADER_FACT, RankWords.header(subject.name(), group, ranking.weeks()));
            facts.put(RANK_LINE_FACT, RankWords.line(ranking, placement.get()));
        } else {
            facts.put("noRank", ranking.unranked().stream()
                    .filter(entry -> entry.id().equals(subject.gsisId()))
                    .findFirst()
                    .map(entry -> entry.reason() == Ranking.Reason.BELOW_MINIMUM
                            ? "his %s are under the %d a rank needs".formatted(
                                    RankWords.count(entry.sample(), ranking.stat().sampleUnit()),
                                    ranking.population().minimumSample())
                            : "no stored source holds this stat for him")
                    .orElse("no stored source lists him for this stat"));
        }
        return new EvidenceItem(PREFIX + "rank-" + slug(ranking) + "-" + subject.id(),
                ranking.stat().source(), Optional.empty(), now,
                "where he ranks among %s this season".formatted(group),
                facts);
    }

    private static String slug(Ranking ranking) {
        return ranking.stat().name().toLowerCase(Locale.ROOT).replace('_', '.');
    }

    private static boolean single(Subject subject) {
        return subject.window().reach() == StatsSpan.Reach.WEEK;
    }

    private static boolean runs(Subject subject) {
        return subject.position() == Position.RB || subject.position() == Position.QB;
    }

    private static String unknown(String source, Subject subject, UsageTotals.Part<?> part) {
        return UNKNOWN + "%s does not hold %s's %s".formatted(source, subject.team(),
                part.missing().isEmpty() ? subject.window().label() : weeks(part.missing()));
    }

    private static void missingWeeks(Map<String, String> facts, UsageTotals.Part<?> part) {
        if (!part.missing().isEmpty()) {
            facts.put("countedWeeks", weeks(part.counted()));
            facts.put("weeksNotHeld", weeks(part.missing()));
        }
    }

    private static String weeks(List<Integer> weeks) {
        List<String> numbers = weeks.stream().map(String::valueOf).toList();
        return (numbers.size() == 1 ? "week " : "weeks ") + String.join(", ", numbers);
    }

    private static String share(int part, int whole) {
        return whole == 0 ? UNKNOWN + "his team had none" : RankWords.percent((double) part
                / whole);
    }

    private static String percentOr(OptionalDouble share, String unknown) {
        return share.isPresent() ? RankWords.percent(share.getAsDouble()) : UNKNOWN + unknown;
    }

    private static String decimalOr(OptionalDouble value, int places, String unknown) {
        return value.isPresent() ? decimal(value.getAsDouble(), places) : UNKNOWN + unknown;
    }

    private static String decimal(double value, int places) {
        return String.format(Locale.ROOT, "%." + places + "f", value);
    }

    private static EvidenceItem item(String fact, Subject subject, String basis, Instant now,
            Map<String, String> facts) {
        return new EvidenceItem(PREFIX + fact + "-" + subject.id(), "nflverse",
                Optional.empty(), now, basis, facts);
    }
}
