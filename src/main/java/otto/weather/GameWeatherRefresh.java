package otto.weather;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import otto.alerts.SelfReportService;
import otto.nflverse.NflverseStore;
import otto.nflverse.Schedule;
import otto.sleeper.SourceResult;

/**
 * The hourly game-weather job. It asks for every forecast in one request, and
 * makes none when no outdoor game is in the next day.
 */
@Component
public class GameWeatherRefresh {

    private static final Duration AHEAD = Duration.ofDays(1);

    private final NflverseStore nflverse;
    private final OpenMeteoClient openMeteo;
    private final GameWeather weather;
    private final SelfReportService selfReport;
    private final Clock clock;

    GameWeatherRefresh(NflverseStore nflverse, OpenMeteoClient openMeteo, GameWeather weather,
            SelfReportService selfReport, Clock clock) {
        this.nflverse = nflverse;
        this.openMeteo = openMeteo;
        this.weather = weather;
        this.selfReport = selfReport;
        this.clock = clock;
    }

    /** Returns whether a game is close enough to kickoff to have its forecast read. */
    static boolean due(Schedule.Game game, Instant now) {
        return !game.started(now) && game.kickoffListed()
                && !game.kickoff().isAfter(now.plus(AHEAD));
    }

    /**
     * Reads the forecast for each outdoor game in the last day before its
     * kickoff. When the service doesn't answer, the stored forecasts stay
     * until they are too old to use.
     *
     * <p>Side effects: at most one request to Open-Meteo and one write of
     * the stored forecasts, and an operator message when the service goes
     * down or comes back.
     *
     * @return one line on what was read, for the job's log
     */
    public String refresh() {
        Instant now = clock.instant();
        List<Schedule.Game> games = new ArrayList<>();
        List<Venues.Exposure.Outdoors> places = new ArrayList<>();
        nflverse.schedule().ifPresent(schedule -> schedule.rows().stream()
                .filter(game -> due(game, now))
                .forEach(game -> {
                    if (Venues.of(game) instanceof Venues.Exposure.Outdoors place) {
                        games.add(game);
                        places.add(place);
                    }
                }));
        if (games.isEmpty()) {
            return "no outdoor game in the next day";
        }
        SourceResult<List<Map<Instant, OpenMeteoClient.Hour>>> read = openMeteo.hourly(places);
        selfReport.reportIfUnavailable(read);
        return switch (read) {
            case SourceResult.Unavailable<List<Map<Instant, OpenMeteoClient.Hour>>> unavailable ->
                    "unavailable: " + unavailable.reason();
            case SourceResult.Ok<List<Map<Instant, OpenMeteoClient.Hour>>> ok -> {
                Map<String, Forecast> forecasts = new LinkedHashMap<>();
                for (int index = 0; index < games.size(); index++) {
                    Schedule.Game game = games.get(index);
                    Forecast.of(game.kickoff(), now, ok.value().get(index))
                            .ifPresent(forecast -> forecasts.put(game.gameId(), forecast));
                }
                weather.store(new GameWeather.Forecasts(forecasts));
                yield "%d of %d outdoor games".formatted(forecasts.size(), games.size());
            }
        };
    }
}
