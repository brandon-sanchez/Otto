package otto.analytics;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import otto.advice.EvidenceItem;
import otto.matchup.FormationFacts;
import otto.matchup.Position;
import otto.matchup.RankWords;
import otto.matchup.Ranking;
import otto.nflverse.FeedId;
import otto.nflverse.NflverseStore;
import otto.nflverse.PlayerUsage;
import otto.nflverse.UsageTotals;

@Component
final class UsageFactProvider implements FactProvider {

    private static final String NO_PLAY_BY_PLAY = "Otto has no play-by-play stored for his games";

    private static final String TOO_FEW_GAMES =
            "Otto has %s stored for fewer than two of his games this season";

    @Override
    public List<PlayerFact> about(Subject subject) {
        return switch (subject.season()) {
            case Subject.Season.NoGames none -> (catches(subject)
                            ? Stream.of(PlayerFact.Kind.USAGE, PlayerFact.Kind.TREND,
                                    PlayerFact.Kind.EXPECTED_POINTS,
                                    PlayerFact.Kind.FTN_CHARTING)
                            : Stream.of(PlayerFact.Kind.USAGE,
                                    PlayerFact.Kind.EXPECTED_POINTS))
                    .<PlayerFact>map(kind -> new PlayerFact.Unknown(kind, none.reason()))
                    .toList();
            case Subject.Season.Played played -> {
                UsageTotals totals = UsageTotals.of(played.games());
                yield Stream.of(looks(subject, played, totals), carries(subject, played, totals),
                                trend(subject, played), expectedPoints(subject, played, totals),
                                firstReads(subject, played, totals),
                                formations(subject, played, totals),
                                weeksLeftOut(subject, totals))
                        .flatMap(List::stream)
                        .toList();
            }
        };
    }

    private static List<PlayerFact> looks(Subject subject, Subject.Season.Played played,
            UsageTotals totals) {
        UsageTotals.Looks looks = totals.looks().value();
        if (looks == null) {
            return List.of(new PlayerFact.Unknown(PlayerFact.Kind.USAGE,
                    "goalLineAndDownfieldWork", NO_PLAY_BY_PLAY));
        }
        Map<String, String> facts = new LinkedHashMap<>();
        if (catches(subject)) {
            facts.put("redZoneTargets", String.valueOf(looks.redZoneTargets()));
            facts.put("endZoneTargets", String.valueOf(looks.endZoneTargets()));
            facts.put("airYards", String.valueOf(looks.airYards()));
        }
        if (runs(subject)) {
            facts.put("redZoneCarries", String.valueOf(looks.redZoneCarries()));
        }
        facts.put("weeks", weeks(played, totals.looks()));
        return List.of(known(PlayerFact.Kind.USAGE, "usage-season", subject,
                List.of(FeedId.PLAY_BY_PLAY),
                "his work near the goal line and downfield " + season(played), facts));
    }

    private static List<PlayerFact> carries(Subject subject, Subject.Season.Played played,
            UsageTotals totals) {
        if (!runs(subject)) {
            return List.of();
        }
        UsageTotals.Volume volume = totals.volume().value();
        return List.of(volume == null
                ? new PlayerFact.Unknown(PlayerFact.Kind.USAGE, "carries",
                        "Otto has no carries stored for his games")
                : known(PlayerFact.Kind.USAGE, "carries", subject, List.of(FeedId.WEEKLY_STATS),
                        "how much of his team's running he did " + season(played),
                        Map.of("carries", "%d of his team's %d".formatted(volume.carries(),
                                        volume.teamCarries()),
                                "weeks", weeks(played, totals.volume()))));
    }

    private static List<PlayerFact> trend(Subject subject, Subject.Season.Played played) {
        if (!catches(subject)) {
            return List.of();
        }
        List<PlayerUsage.Game> games = played.priorSeasonFinal() ? List.of() : played.games();
        Map<String, String> facts = new LinkedHashMap<>();
        List<FeedId> feeds = new ArrayList<>();
        List<PlayerFact> found = new ArrayList<>();
        Optional<ShareTrend> targets = ShareTrend.of(ShareTrend.Stat.TARGET_SHARE, games);
        targets.ifPresentOrElse(trend -> {
            feeds.add(FeedId.WEEKLY_STATS);
            facts.put("targetShare", trend.words());
            if (subject.position() == Position.RB) {
                facts.put("carryShare", ShareTrend.of(ShareTrend.Stat.CARRY_SHARE, games)
                        .orElseThrow().words());
            }
        }, () -> found.add(new PlayerFact.Unknown(PlayerFact.Kind.TREND,
                TOO_FEW_GAMES.formatted("targets and carries"))));
        ShareTrend.of(ShareTrend.Stat.SNAP_SHARE, games).ifPresentOrElse(trend -> {
            feeds.add(FeedId.SNAP_COUNTS);
            facts.put("snapShare", trend.words());
        }, () -> {
            if (targets.isPresent()) {
                found.add(new PlayerFact.Unknown(PlayerFact.Kind.TREND, "snapShareTrend",
                        TOO_FEW_GAMES.formatted("snap counts")));
            }
        });
        if (!facts.isEmpty()) {
            found.add(known(PlayerFact.Kind.TREND, "usage-trend", subject, feeds,
                    "whether his role is growing or shrinking", facts));
        }
        return found;
    }

    private static List<PlayerFact> expectedPoints(Subject subject, Subject.Season.Played played,
            UsageTotals totals) {
        UsageTotals.Part<UsageTotals.Expected> part = totals.expected();
        if (part.value() == null) {
            return List.of(new PlayerFact.Unknown(PlayerFact.Kind.EXPECTED_POINTS,
                    "Otto has no expected fantasy points stored for his games"));
        }
        int games = part.counted().size();
        String scored = decimal(part.value().points() / games);
        String worth = decimal(part.value().expectedPoints() / games);
        String comparison = scored.equals(worth) ? "about as much as"
                : part.value().points() > part.value().expectedPoints() ? "more than" : "less than";
        return List.of(known(PlayerFact.Kind.EXPECTED_POINTS, "expected-points", subject,
                List.of(FeedId.EXPECTED_POINTS),
                "what he scored against what his chances were worth on average, in full PPR and "
                        + "not the league's scoring",
                Map.of("scoredPerGame", scored,
                        "chancesWereWorthPerGame", worth,
                        "difference",
                        "he has scored %s his chances were worth".formatted(comparison),
                        "weeks", weeks(played, part))));
    }

    private static List<PlayerFact> firstReads(Subject subject, Subject.Season.Played played,
            UsageTotals totals) {
        if (!catches(subject)) {
            return List.of();
        }
        UsageTotals.Part<Integer> reads = totals.firstReads();
        return List.of(reads.value() == null
                ? new PlayerFact.Unknown(PlayerFact.Kind.FTN_CHARTING,
                        totals.looks().value() == null ? NO_PLAY_BY_PLAY
                                : "Otto has no FTN charting stored for his games")
                : known(PlayerFact.Kind.FTN_CHARTING, "first-reads", subject,
                        List.of(FeedId.FTN_CHARTING, FeedId.PLAY_BY_PLAY),
                        "how often he was the first receiver his quarterback looked for",
                        Map.of("firstReadTargets", String.valueOf(reads.value()),
                                "weeks", weeks(played, reads))));
    }

    private static List<PlayerFact> formations(Subject subject, Subject.Season.Played played,
            UsageTotals totals) {
        if (!catches(subject) || totals.firstReads().value() == null) {
            return List.of();
        }
        UsageTotals.Part<PlayerUsage.Formations> work = totals.formations();
        if (work.value() == null) {
            return List.of(new PlayerFact.Unknown(PlayerFact.Kind.FTN_CHARTING, "workByFormation",
                    "Otto has no FTN formations stored for his games"));
        }
        Map<String, String> facts = FormationFacts.of(work.value(), subject.position());
        facts.put("weeks", weeks(played, work));
        return List.of(known(PlayerFact.Kind.FTN_CHARTING, "formations", subject,
                List.of(FeedId.FTN_CHARTING, FeedId.PLAY_BY_PLAY),
                "his work by how the play looked", facts));
    }

    private static List<PlayerFact> weeksLeftOut(Subject subject, UsageTotals totals) {
        Stream<Optional<PlayerFact>> everyPosition = Stream.of(
                weeksLeftOut(PlayerFact.Kind.USAGE, "goalLineAndDownfieldWeeksLeftOut",
                        "play-by-play", totals.looks()),
                weeksLeftOut(PlayerFact.Kind.EXPECTED_POINTS, "expectedPointsWeeksLeftOut",
                        "expected fantasy points", totals.expected()));
        Stream<Optional<PlayerFact>> byPosition = catches(subject)
                ? Stream.of(
                        weeksLeftOut(PlayerFact.Kind.USAGE, "snapShareWeeksLeftOut",
                                "snap counts", totals.snaps()),
                        weeksLeftOut(PlayerFact.Kind.USAGE, "targetAndCarryShareWeeksLeftOut",
                                "targets or carries", totals.volume()),
                        weeksLeftOut(PlayerFact.Kind.FTN_CHARTING, "firstReadWeeksLeftOut",
                                "first-read charting", totals.firstReads()))
                : Stream.of(weeksLeftOut(PlayerFact.Kind.USAGE, "carryWeeksLeftOut", "carries",
                        totals.volume()));
        return Stream.concat(everyPosition, byPosition).flatMap(Optional::stream).toList();
    }

    private static Optional<PlayerFact> weeksLeftOut(PlayerFact.Kind kind, String gapName,
            String what, UsageTotals.Part<?> part) {
        if (part.counted().isEmpty() || part.missing().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new PlayerFact.Unknown(kind, gapName,
                "Otto has no %s for him in %s".formatted(what, ShareTrend.listed(part.missing()))));
    }

    static PlayerFact.Known known(PlayerFact.Kind kind, String fact, Subject subject,
            List<FeedId> feeds, String about, Map<String, String> facts) {
        Map<String, String> named = new LinkedHashMap<>(facts);
        named.put("subject", subject.name());
        return new PlayerFact.Known(kind, new EvidenceItem(fact + "-" + subject.playerId(),
                NflverseStore.source(feeds), subject.sources().store().newestPublished(feeds),
                subject.now(), about, named));
    }

    private static boolean catches(Subject subject) {
        return subject.position() != Position.QB;
    }

    private static boolean runs(Subject subject) {
        return subject.position() == Position.RB || subject.position() == Position.QB;
    }

    private static String season(Subject.Season.Played played) {
        return played.priorSeasonFinal() ? "last season" : "this season";
    }

    private static String weeks(Subject.Season.Played played, UsageTotals.Part<?> part) {
        return weeks(played.year(), played.priorSeasonFinal(), part);
    }

    static String weeks(String season, boolean priorSeasonFinal, UsageTotals.Part<?> part) {
        return RankWords.weeks(new Ranking.Weeks(season, priorSeasonFinal,
                part.counted().getFirst(), part.counted().getLast()))
                + ShareTrend.without(part);
    }

    private static String decimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
