package otto.ask;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import otto.analytics.ShareTrend;
import otto.format.TelegramHtml;
import otto.matchup.RankWords;
import otto.nflverse.PlayerUsage;
import otto.nflverse.Schedule;

/** Writes one player's stat as a line for each week, then which way it is heading. */
final class StatTrend {

    /** How many of his team's games a trend lists when the user names no span. */
    static final int DEFAULT_GAMES = 6;

    private StatTrend() {
    }

    enum Stat {
        SNAP_SHARE("snap share"),
        TARGET_SHARE("target share"),
        CARRY_SHARE("carry share"),
        FANTASY_POINTS("fantasy points");

        private final String label;

        Stat(String label) {
            this.label = label;
        }

        /** Reads a stat's name as the chat tool writes it, such as "snap_share". */
        static Optional<Stat> parse(String name) {
            return Stream.of(values())
                    .filter(stat -> stat.name().equalsIgnoreCase(name == null ? ""
                            : name.strip().replaceAll("[ -]+", "_")))
                    .findFirst();
        }
    }

    static String ofShare(Stat stat, PlayerStatsEvidence.Subject subject, PlayerUsage usage,
            Schedule schedule) {
        Map<Integer, PlayerUsage.Game> played = subject.games().stream()
                .collect(Collectors.toMap(PlayerUsage.Game::week, Function.identity()));
        String weeks = byWeek(subject, usage, schedule, week -> played.containsKey(week)
                ? share(stat, played.get(week))
                : subject.didNotPlay().contains(week) ? "didn't play"
                : subject.notPublished().contains(week) ? "not published yet"
                : "no stats stored");
        return message(subject, stat.label, usage, weeks,
                direction(trend(stat), subject, usage));
    }

    static String ofPoints(PlayerStatsEvidence.Subject subject, LeaguePoints.Report report,
            String leagueName, PlayerUsage usage, Schedule schedule) {
        Map<Integer, LeaguePoints.Game> games = report.games().stream()
                .collect(Collectors.toMap(LeaguePoints.Game::week, Function.identity()));
        String weeks = byWeek(subject, usage, schedule, week -> switch (games.get(week)) {
            case LeaguePoints.Scored scored ->
                    String.format(Locale.ROOT, "%.1f", scored.points());
            case LeaguePoints.DidNotPlay _ -> "didn't play";
            case LeaguePoints.Unknown _ -> "not published yet";
        });
        return message(subject, Stat.FANTASY_POINTS.label + " in " + leagueName, usage, weeks,
                "Points swing a lot from week to week, so I don't call a direction on them.");
    }

    private static String message(PlayerStatsEvidence.Subject subject, String stat,
            PlayerUsage usage, String weeks, String direction) {
        return "%s\n%s\n\n%s".formatted(TelegramHtml.bold("%s's %s, %s".formatted(
                subject.name(), stat, usage.season())), weeks, direction);
    }

    private static String byWeek(PlayerStatsEvidence.Subject subject, PlayerUsage usage,
            Schedule schedule, Function<Integer, String> figure) {
        List<Integer> played = subject.window().weeks();
        Set<Integer> scheduled = new HashSet<>();
        for (Schedule.Game game : schedule.rows()) {
            if (game.season().equals(usage.season())
                    && (game.home().equals(subject.team()) || game.away().equals(subject.team()))) {
                scheduled.add(game.week());
            }
        }
        int last = Math.max(played.getLast(),
                schedule.latestCompletedWeek(usage.season()).orElse(0));
        List<String> lines = new ArrayList<>();
        IntStream.rangeClosed(played.getFirst(), last).forEach(week -> {
            if (played.contains(week)) {
                lines.add("Week %d: %s".formatted(week, figure.apply(week)));
            } else if (!scheduled.contains(week)) {
                lines.add("Week %d: bye".formatted(week));
            }
        });
        return String.join("\n", lines);
    }

    private static String share(Stat stat, PlayerUsage.Game game) {
        if (stat == Stat.SNAP_SHARE) {
            return game.snaps() == null ? "no snap counts yet" : "%s (%s)".formatted(
                    RankWords.percent(game.snaps().share()),
                    RankWords.count(game.snaps().offenseSnaps(), "snaps"));
        }
        if (game.volume() == null) {
            return "not published yet";
        }
        return stat == Stat.TARGET_SHARE
                ? share(game.volume().targets(), game.volume().teamTargets())
                : share(game.volume().carries(), game.volume().teamCarries());
    }

    private static String share(int his, int teams) {
        return teams == 0 ? "his team had none" : "%s (%d of %d)".formatted(
                RankWords.percent((double) his / teams), his, teams);
    }

    private static ShareTrend.Stat trend(Stat stat) {
        return switch (stat) {
            case SNAP_SHARE -> ShareTrend.Stat.SNAP_SHARE;
            case TARGET_SHARE -> ShareTrend.Stat.TARGET_SHARE;
            case CARRY_SHARE -> ShareTrend.Stat.CARRY_SHARE;
            case FANTASY_POINTS -> throw new IllegalArgumentException("points are not a share");
        };
    }

    private static String direction(ShareTrend.Stat stat, PlayerStatsEvidence.Subject subject,
            PlayerUsage usage) {
        if (usage.priorSeasonFinal()) {
            return "That's last season, so it says nothing about his role now.";
        }
        return ShareTrend.of(stat, usage.games(subject.gsisId()))
                .map(trend -> switch (trend.direction()) {
                    case RISING -> "His role is growing: ";
                    case FALLING -> "His role is shrinking: ";
                    case STEADY -> "His role is holding steady: ";
                    case TOO_EARLY -> "It's too early to call: ";
                } + trend.comparison() + ".")
                .orElse("I need two games to say which way it's heading.");
    }
}
