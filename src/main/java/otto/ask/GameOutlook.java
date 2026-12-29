package otto.ask;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import otto.advice.ToolAnswer;
import otto.format.TelegramHtml;
import otto.league.UserWeek;
import otto.matchup.BettingLine;
import otto.matchup.TeamNames;
import otto.nflverse.NflverseStore;
import otto.nflverse.Schedule;
import otto.weather.Forecast;
import otto.weather.GameWeather;

/**
 * Lists this week's games by how many points betting markets expect in them,
 * then the weather that could change them.
 */
@Component
class GameOutlook {

    private static final DateTimeFormatter READ_AT = DateTimeFormatter
            .ofPattern("EEE MMM d, h:mm a 'ET'", Locale.US).withZone(ZoneId.of("America/New_York"));

    private static final Comparator<Schedule.Game> HIGHEST_TOTAL_FIRST =
            Comparator.<Schedule.Game>comparingDouble(game -> -game.line().total())
                    .thenComparing(Schedule.Game::kickoff)
                    .thenComparing(Schedule.Game::gameId);

    private final NflverseStore nflverse;
    private final GameWeather weather;

    GameOutlook(NflverseStore nflverse, GameWeather weather) {
        this.nflverse = nflverse;
        this.weather = weather;
    }

    /** @param message the games as Telegram HTML, highest total first */
    record Report(int week, String message) {
    }

    /**
     * Returns the week's games that have yet to start, highest total first,
     * each with the user's players in it, and any weather that matters.
     *
     * @param everyGame true for every NFL game, false for only the games
     *        with a starter or bench player of the user's
     * @return the report, or why there is none in words fit to show the user
     */
    ToolAnswer<Report> of(UserWeek team, boolean everyGame, Instant now) {
        Optional<Schedule> schedule = nflverse.schedule();
        if (schedule.isEmpty() || team.week().weekNumber().isEmpty()) {
            return ToolAnswer.unavailable("no NFL schedule is stored for this week yet");
        }
        int week = team.week().weekNumber().getAsInt();
        Map<String, List<String>> players = playersByNflTeam(team);
        List<Schedule.Game> games = schedule.get().week(week).stream()
                .filter(game -> everyGame || players.containsKey(game.home())
                        || players.containsKey(game.away()))
                .toList();
        List<Schedule.Game> ahead = games.stream().filter(game -> !game.started(now)).toList();
        if (ahead.isEmpty()) {
            return ToolAnswer.unavailable(games.isEmpty()
                    ? "none of your players has a game in week " + week
                    : "every one of those games in week %d has started".formatted(week));
        }
        List<Schedule.Game> priced = ahead.stream()
                .filter(game -> game.line().total() != null)
                .sorted(HIGHEST_TOTAL_FIRST)
                .toList();
        List<String> parts = new ArrayList<>();
        parts.add(priced.isEmpty()
                ? "No point totals are posted for those games in week %d yet.".formatted(week)
                : TelegramHtml.bold("%s in week %d, highest total first".formatted(
                        everyGame ? "NFL games" : "Your games", week)));
        priced.forEach(game -> parts.add(lines(game, players)));
        listed("No total posted", ahead.stream().filter(game -> !priced.contains(game)))
                .ifPresent(parts::add);
        listed("Already started", games.stream().filter(game -> game.started(now)))
                .ifPresent(parts::add);
        if (!priced.isEmpty()) {
            parts.add("Lines as of " + READ_AT.format(schedule.get().assetUpdatedAt()));
        }
        parts.add(weather(ahead, now));
        return ToolAnswer.of(new Report(week, String.join("\n\n", parts)));
    }

    private String weather(List<Schedule.Game> ahead, Instant now) {
        List<String> bad = new ArrayList<>();
        List<Instant> read = new ArrayList<>();
        Map<String, List<String>> unknown = new LinkedHashMap<>();
        for (Schedule.Game game : ahead) {
            switch (weather.of(game, now)) {
                case GameWeather.Outlook.Indoors _ -> {
                }
                case GameWeather.Outlook.Unknown(String reason) ->
                        unknown.computeIfAbsent(reason, _ -> new ArrayList<>()).add(name(game));
                case GameWeather.Outlook.Known(Forecast forecast) -> {
                    read.add(forecast.retrievedAt());
                    if (!forecast.thatMatters().isEmpty()) {
                        bad.add("%s: %s".formatted(name(game),
                                String.join(", ", forecast.thatMatters().values())));
                    }
                }
            }
        }
        List<String> lines = new ArrayList<>();
        if (!bad.isEmpty()) {
            lines.add(TelegramHtml.bold("Weather to plan for"));
            lines.addAll(bad);
        } else if (!read.isEmpty()) {
            lines.add("No wind, rain, snow or cold worth worrying about in the forecast.");
        } else if (unknown.isEmpty()) {
            lines.add("Weather won't matter: every game is indoors.");
        }
        unknown.forEach((reason, games) -> lines.add("No forecast for %s: %s"
                .formatted(String.join(", ", games), reason)));
        read.stream().max(Comparator.naturalOrder()).ifPresent(at ->
                lines.add("Forecast by Open-Meteo.com, " + READ_AT.format(at)));
        return String.join("\n", lines);
    }

    private static String lines(Schedule.Game game, Map<String, List<String>> players) {
        List<String> lines = new ArrayList<>();
        lines.add("%s: %s points".formatted(TelegramHtml.bold(name(game)),
                BettingLine.points(game.line().total())));
        Stream.of(game.home(), game.away())
                .max(Comparator.comparingDouble(team -> game.favoredBy(team).orElse(0)))
                .filter(favorite -> game.impliedTotal(favorite).isPresent())
                .ifPresent(favorite -> lines.add("%s, %s".formatted(implied(game, favorite),
                        implied(game, game.opponent(favorite)))));
        String yours = Stream.of(game.away(), game.home())
                .flatMap(team -> players.getOrDefault(team, List.of()).stream())
                .map(TelegramHtml::escape)
                .collect(Collectors.joining(", "));
        if (!yours.isEmpty()) {
            lines.add("Yours: " + yours);
        }
        return String.join("\n", lines);
    }

    private static String implied(Schedule.Game game, String team) {
        return "%s implied for %s".formatted(TeamNames.nickname(team),
                BettingLine.points(game.impliedTotal(team).orElseThrow()));
    }

    private static Optional<String> listed(String label, Stream<Schedule.Game> games) {
        String names = games.map(GameOutlook::name).collect(Collectors.joining(", "));
        return names.isEmpty() ? Optional.empty() : Optional.of(label + ": " + names);
    }

    private static String name(Schedule.Game game) {
        return "%s at %s".formatted(TeamNames.nickname(game.away()),
                TeamNames.nickname(game.home()));
    }

    private static Map<String, List<String>> playersByNflTeam(UserWeek team) {
        Map<String, List<String>> players = new LinkedHashMap<>();
        Stream.concat(
                        team.starters().stream().map(id -> Map.entry(id, "")),
                        team.bench().stream().map(id -> Map.entry(id, " (bench)")))
                .filter(player -> team.team(player.getKey()) != null)
                .forEach(player -> players
                        .computeIfAbsent(team.team(player.getKey()), _ -> new ArrayList<>())
                        .add(team.name(player.getKey()) + player.getValue()));
        return players;
    }
}
