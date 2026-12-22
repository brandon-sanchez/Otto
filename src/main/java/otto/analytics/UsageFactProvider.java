package otto.analytics;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.DoubleFunction;
import java.util.function.Function;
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

    private static final double MIN_SHARE_CHANGE = 0.03;

    private static final double MIN_EXPECTED_POINTS_CHANGE = 1.0;

    @Override
    public List<PlayerFact> about(Subject subject) {
        return switch (subject.season()) {
            case Subject.Season.NoGames none -> Stream.of(PlayerFact.Kind.USAGE,
                            PlayerFact.Kind.TREND, PlayerFact.Kind.EXPECTED_POINTS,
                            PlayerFact.Kind.FTN_CHARTING)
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
        if (subject.position() != Position.QB) {
            facts.put("redZoneTargets", String.valueOf(looks.redZoneTargets()));
            facts.put("endZoneTargets", String.valueOf(looks.endZoneTargets()));
            facts.put("airYards", String.valueOf(looks.airYards()));
        }
        if (runs(subject)) {
            facts.put("redZoneCarries", String.valueOf(looks.redZoneCarries()));
            UsageTotals.Volume volume = totals.volume().value();
            if (volume != null) {
                facts.put("carries", "%d of his team's %d".formatted(volume.carries(),
                        volume.teamCarries()));
            }
        }
        facts.put("weeks", weeks(played, totals.looks().counted()));
        return List.of(known(PlayerFact.Kind.USAGE, "usage-season", subject,
                List.of(FeedId.PLAY_BY_PLAY, FeedId.WEEKLY_STATS),
                "his work near the goal line and downfield this season", facts));
    }

    private static List<PlayerFact> trend(Subject subject, Subject.Season.Played played) {
        List<PlayerUsage.Game> games = played.games();
        if (played.priorSeasonFinal() || games.size() < 2) {
            return List.of(new PlayerFact.Unknown(PlayerFact.Kind.TREND,
                    "he has played fewer than two games this season"));
        }
        int split = games.size() - latestGameCount(games.size());
        Move move = new Move(games.subList(split, games.size()), games.subList(0, split));

        Map<String, String> facts = new LinkedHashMap<>();
        if (subject.position() != Position.QB) {
            move.of(totals -> share(totals, UsageTotals.Volume::targets,
                            UsageTotals.Volume::teamTargets), MIN_SHARE_CHANGE,
                            RankWords::percent)
                    .ifPresent(words -> facts.put("targetShare", words));
        }
        if (subject.position() == Position.RB) {
            move.of(totals -> share(totals, UsageTotals.Volume::carries,
                            UsageTotals.Volume::teamCarries), MIN_SHARE_CHANGE,
                            RankWords::percent)
                    .ifPresent(words -> facts.put("carryShare", words));
        }
        List<FeedId> feeds = new ArrayList<>(facts.isEmpty() ? List.of()
                : List.of(FeedId.WEEKLY_STATS));
        move.of(totals -> totals.expectedPerGame().value(), MIN_EXPECTED_POINTS_CHANGE,
                        UsageFactProvider::decimal)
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

    private record Move(List<PlayerUsage.Game> latest, List<PlayerUsage.Game> before) {

        Optional<String> of(Function<UsageTotals, OptionalDouble> figure, double minimumChange,
                DoubleFunction<String> words) {
            OptionalDouble now = figure.apply(UsageTotals.of(latest));
            OptionalDouble then = figure.apply(UsageTotals.of(before));
            if (now.isEmpty() || then.isEmpty()) {
                return Optional.empty();
            }
            double change = now.getAsDouble() - then.getAsDouble();
            String direction = Math.abs(change) < minimumChange ? "about the same as"
                    : change > 0 ? "up from" : "down from";
            return Optional.of("%s in %s, %s %s in %s".formatted(words.apply(now.getAsDouble()),
                    span(latest), direction, words.apply(then.getAsDouble()), span(before)));
        }
    }

    private static OptionalDouble share(UsageTotals totals, ToIntFunction<UsageTotals.Volume> his,
            ToIntFunction<UsageTotals.Volume> teams) {
        UsageTotals.Volume volume = totals.volume().value();
        return volume == null || teams.applyAsInt(volume) == 0 ? OptionalDouble.empty()
                : OptionalDouble.of((double) his.applyAsInt(volume) / teams.applyAsInt(volume));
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
        if (subject.position() == Position.QB) {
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
