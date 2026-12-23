package otto.analytics;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.DoubleFunction;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import otto.advice.EvidenceItem;
import otto.matchup.Position;
import otto.matchup.RankWords;
import otto.matchup.Ranking;
import otto.nflverse.FeedId;
import otto.nflverse.NflverseStore;
import otto.nflverse.PlayerUsage;
import otto.nflverse.UsageTotals;

@Component
final class UsageFactProvider implements FactProvider {

    private static final int MAX_LATEST_GAMES = 3;

    private static final int MIN_SHARE_CHANGE_PERCENT = 8;

    private static final double MIN_Z_SCORE = 2.0;

    private static final double MIN_EXPECTED_POINTS_CHANGE = 1.0;

    @Override
    public List<PlayerFact> about(Subject subject) {
        return switch (subject.season()) {
            case Subject.Season.NoGames none -> Stream.of(PlayerFact.Kind.USAGE,
                            PlayerFact.Kind.TREND, PlayerFact.Kind.EXPECTED_POINTS,
                            PlayerFact.Kind.FTN_CHARTING)
                    .filter(kind -> kind != PlayerFact.Kind.FTN_CHARTING
                            || catches(subject))
                    .<PlayerFact>map(kind -> new PlayerFact.Unknown(kind, none.reason()))
                    .toList();
            case Subject.Season.Played played -> {
                UsageTotals totals = UsageTotals.of(played.games());
                yield Stream.of(work(subject, played, totals), trend(subject, played),
                                expectedPoints(subject, played, totals),
                                firstReads(subject, played, totals))
                        .flatMap(List::stream)
                        .toList();
            }
        };
    }

    private static List<PlayerFact> work(Subject subject, Subject.Season.Played played,
            UsageTotals totals) {
        UsageTotals.Looks looks = totals.looks().value();
        if (looks == null) {
            return List.of(new PlayerFact.Unknown(PlayerFact.Kind.USAGE,
                    "goalLineAndDownfieldWork", "Otto has no play-by-play stored for his games"));
        }
        Map<String, String> facts = new LinkedHashMap<>();
        List<FeedId> feeds = new ArrayList<>(List.of(FeedId.PLAY_BY_PLAY));
        if (catches(subject)) {
            facts.put("redZoneTargets", String.valueOf(looks.redZoneTargets()));
            facts.put("endZoneTargets", String.valueOf(looks.endZoneTargets()));
            facts.put("airYards", String.valueOf(looks.airYards()));
        }
        if (runs(subject)) {
            facts.put("redZoneCarries", String.valueOf(looks.redZoneCarries()));
            UsageTotals.Volume volume = totals.volume().value();
            if (volume != null) {
                facts.put("carries", "%d of his team's %d in %s".formatted(volume.carries(),
                        volume.teamCarries(), weeks(played, totals.volume().counted())));
                feeds.add(FeedId.WEEKLY_STATS);
            }
        }
        facts.put("weeks", weeks(played, totals.looks().counted()));
        return List.of(known(PlayerFact.Kind.USAGE, "usage-season", subject, feeds,
                "his work near the goal line and downfield this season", facts));
    }

    private static List<PlayerFact> trend(Subject subject, Subject.Season.Played played) {
        List<PlayerUsage.Game> games = played.games();
        if (played.priorSeasonFinal() || games.size() < 2) {
            return List.of(new PlayerFact.Unknown(PlayerFact.Kind.TREND,
                    "he has played fewer than two games this season"));
        }
        int split = games.size() - latestGameCount(games.size());
        Move move = new Move(Stretch.of(games.subList(split, games.size())),
                Stretch.of(games.subList(0, split)));

        Map<String, String> facts = new LinkedHashMap<>();
        if (catches(subject)) {
            move.ofShare(UsageTotals.Volume::targets, UsageTotals.Volume::teamTargets)
                    .ifPresent(words -> facts.put("targetShare", words));
        }
        if (subject.position() == Position.RB) {
            move.ofShare(UsageTotals.Volume::carries, UsageTotals.Volume::teamCarries)
                    .ifPresent(words -> facts.put("carryShare", words));
        }
        List<FeedId> feeds = new ArrayList<>(facts.isEmpty() ? List.of()
                : List.of(FeedId.WEEKLY_STATS));
        move.ofExpectedPoints()
                .ifPresent(words -> {
                    facts.put("pointsHisChancesWereWorthPerGame", words);
                    feeds.add(FeedId.EXPECTED_POINTS);
                });
        return List.of(facts.isEmpty()
                ? new PlayerFact.Unknown(PlayerFact.Kind.TREND,
                        "no stored source holds his role in both his latest and earlier games")
                : known(PlayerFact.Kind.TREND, "usage-trend", subject, feeds,
                        "whether his role is growing or shrinking; points are full PPR, not "
                                + "the league's scoring", facts));
    }

    private static int latestGameCount(int played) {
        return Math.min(MAX_LATEST_GAMES, played / 2);
    }

    private record Stretch(String weeks, UsageTotals totals) {

        static Stretch of(List<PlayerUsage.Game> games) {
            return new Stretch(span(games), UsageTotals.of(games));
        }
    }

    private record Move(Stretch latest, Stretch before) {

        Optional<String> ofShare(ToIntFunction<UsageTotals.Volume> his,
                ToIntFunction<UsageTotals.Volume> teams) {
            return Share.of(latest.totals(), his, teams).flatMap(now ->
                    Share.of(before.totals(), his, teams).map(then -> {
                        boolean moved = now.isFarFrom(then);
                        String words = words(now.value(), then.value(), moved,
                                RankWords::percent);
                        return moved && !now.differsBeyondLuck(then)
                                ? words + ", but it's too early to tell if his role changed"
                                : words;
                    }));
        }

        Optional<String> ofExpectedPoints() {
            OptionalDouble now = latest.totals().expectedPerGame().value();
            OptionalDouble then = before.totals().expectedPerGame().value();
            if (now.isEmpty() || then.isEmpty()) {
                return Optional.empty();
            }
            boolean moved = Math.abs(now.getAsDouble() - then.getAsDouble())
                    >= MIN_EXPECTED_POINTS_CHANGE;
            return Optional.of(words(now.getAsDouble(), then.getAsDouble(), moved,
                    UsageFactProvider::decimal));
        }

        private String words(double now, double then, boolean moved,
                DoubleFunction<String> written) {
            String direction = !moved ? "about the same as" : now > then ? "up from" : "down from";
            return "%s in %s, %s %s in %s".formatted(written.apply(now), latest.weeks(),
                    direction, written.apply(then), before.weeks());
        }
    }

    private record Share(int his, int teams) {

        static Optional<Share> of(UsageTotals totals, ToIntFunction<UsageTotals.Volume> his,
                ToIntFunction<UsageTotals.Volume> teams) {
            return Optional.ofNullable(totals.volume().value())
                    .map(volume -> new Share(his.applyAsInt(volume), teams.applyAsInt(volume)))
                    .filter(share -> share.teams() > 0);
        }

        double value() {
            return (double) his / teams;
        }

        boolean isFarFrom(Share other) {
            return 100 * Math.abs(his * other.teams - other.his * teams)
                    >= MIN_SHARE_CHANGE_PERCENT * teams * other.teams;
        }

        boolean differsBeyondLuck(Share other) {
            return Math.abs(twoProportionZ(other)) >= MIN_Z_SCORE;
        }

        private double twoProportionZ(Share other) {
            double pooled = (double) (his + other.his) / (teams + other.teams);
            double standardError = Math.sqrt(
                    pooled * (1 - pooled) * (1.0 / teams + 1.0 / other.teams));
            return (value() - other.value()) / standardError;
        }
    }

    private static List<PlayerFact> expectedPoints(Subject subject, Subject.Season.Played played,
            UsageTotals totals) {
        UsageTotals.Part<UsageTotals.Expected> part = totals.expected();
        if (part.value() == null) {
            return List.of(new PlayerFact.Unknown(PlayerFact.Kind.EXPECTED_POINTS,
                    "Otto has no expected fantasy points stored for his games"));
        }
        int games = part.counted().size();
        double scored = part.value().points() / games;
        double worth = part.value().expectedPoints() / games;
        return List.of(known(PlayerFact.Kind.EXPECTED_POINTS, "expected-points", subject,
                List.of(FeedId.EXPECTED_POINTS),
                "what he scored against what his chances were worth on average, in full PPR and "
                        + "not the league's scoring",
                Map.of("scoredPerGame", decimal(scored),
                        "chancesWereWorthPerGame", decimal(worth),
                        "difference", "he has scored %s than his chances were worth".formatted(
                                scored >= worth ? "more" : "less"),
                        "weeks", weeks(played, part.counted()))));
    }

    private static List<PlayerFact> firstReads(Subject subject, Subject.Season.Played played,
            UsageTotals totals) {
        if (!catches(subject)) {
            return List.of();
        }
        UsageTotals.Part<Integer> reads = totals.firstReads();
        return List.of(reads.value() == null
                ? new PlayerFact.Unknown(PlayerFact.Kind.FTN_CHARTING,
                        "FTN has not charted his games")
                : known(PlayerFact.Kind.FTN_CHARTING, "first-reads", subject,
                        List.of(FeedId.FTN_CHARTING, FeedId.PLAY_BY_PLAY),
                        "how often he was the first receiver his quarterback looked for",
                        Map.of("firstReadTargets", String.valueOf(reads.value()),
                                "weeks", weeks(played, reads.counted()))));
    }

    private static PlayerFact.Known known(PlayerFact.Kind kind, String fact, Subject subject,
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

    private static String weeks(Subject.Season.Played played, List<Integer> counted) {
        return RankWords.weeks(new Ranking.Weeks(played.year(), played.priorSeasonFinal(),
                counted.getFirst(), counted.getLast()));
    }

    private static String span(List<PlayerUsage.Game> games) {
        return games.size() == 1 ? "week " + games.getFirst().week()
                : "weeks %d to %d".formatted(games.getFirst().week(), games.getLast().week());
    }

    private static String decimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
