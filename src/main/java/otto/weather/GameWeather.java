package otto.weather;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import otto.nflverse.Schedule;
import otto.storage.JsonStore;

/**
 * Reads the stored game-day forecasts. {@link GameWeatherRefresh} is the
 * only thing that calls the weather service, so reading one never waits on it.
 */
@Component
public class GameWeather {

    /** What a forecast's evidence names as its source. */
    public static final String SOURCE = OpenMeteoClient.SOURCE;

    private static final String DOCUMENT = "game-weather";

    private static final Duration STALE_AFTER = Duration.ofHours(6);

    private final JsonStore store;

    GameWeather(JsonStore store) {
        this.store = store;
    }

    public sealed interface Outlook {

        /** A forecast; {@link Forecast#thatMatters} says whether any of it is worth a mention. */
        record Known(Forecast forecast) implements Outlook {
        }

        record Indoors() implements Outlook {
        }

        /** @param reason why there is no forecast, in words fit to show the user */
        record Unknown(String reason) implements Outlook {
        }
    }

    /** @param games each forecast by nflverse game id */
    record Forecasts(Map<String, Forecast> games) {
    }

    /**
     * Returns the weather for a game that has yet to start.
     *
     * <p>Side effect: reads the stored forecasts for a game outdoors.
     */
    public Outlook of(Schedule.Game game, Instant now) {
        return switch (Venues.of(game)) {
            case Venues.Exposure.Covered _ -> new Outlook.Indoors();
            case Venues.Exposure.Unknown unknown -> new Outlook.Unknown(unknown.reason());
            case Venues.Exposure.Outdoors _ -> forecast(game, now);
        };
    }

    private Outlook forecast(Schedule.Game game, Instant now) {
        if (!GameWeatherRefresh.due(game, now)) {
            return new Outlook.Unknown("the forecast is read in the last day before kickoff");
        }
        return Optional.ofNullable(stored().games().get(game.gameId()))
                .filter(forecast -> forecast.kickoff().equals(game.kickoff())
                        && now.isBefore(forecast.retrievedAt().plus(STALE_AFTER)))
                .<Outlook>map(Outlook.Known::new)
                .orElseGet(() -> new Outlook.Unknown("the forecast hasn't been read in the last few hours"));
    }

    Forecasts stored() {
        return store.read(DOCUMENT, Forecasts.class).orElseGet(() -> new Forecasts(Map.of()));
    }

    void store(Forecasts forecasts) {
        store.write(DOCUMENT, forecasts);
    }
}
