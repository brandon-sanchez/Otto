package otto.weather;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToDoubleFunction;

/**
 * The weather forecast for one game, from kickoff to about its end. Figures
 * are rounded as they are shown, so what Otto says and what it decides on
 * never disagree.
 *
 * @param kickoff the kickoff it was read for
 * @param windMph the strongest sustained wind
 * @param gustMph the strongest gust
 * @param rainInches rain through the whole game, to a tenth
 * @param snowInches snow through the whole game, to a tenth
 * @param coldestFahrenheit the lowest temperature
 */
public record Forecast(Instant kickoff, Instant retrievedAt, long windMph, long gustMph,
        double rainInches, double snowInches, long coldestFahrenheit) {

    private static final Duration GAME_LENGTH = Duration.ofHours(3);

    private static final double KMH_PER_MPH = 1.609344;

    private static final double MM_PER_INCH = 25.4;

    private static final double CM_PER_INCH = 2.54;

    private static final long WIND_THAT_MATTERS_MPH = 15;

    private static final double RAIN_THAT_MATTERS_INCHES = 0.5;

    private static final double SNOW_THAT_MATTERS_INCHES = 1;

    private static final long COLD_THAT_MATTERS_FAHRENHEIT = 20;

    /** Reads the hours that overlap the game; empty when any of them is missing. */
    static Optional<Forecast> of(Instant kickoff, Instant retrievedAt,
            Map<Instant, OpenMeteoClient.Hour> byEnd) {
        List<OpenMeteoClient.Hour> hours = new ArrayList<>();
        Instant end = kickoff.truncatedTo(ChronoUnit.HOURS);
        do {
            end = end.plus(Duration.ofHours(1));
            OpenMeteoClient.Hour hour = byEnd.get(end);
            if (hour == null) {
                return Optional.empty();
            }
            hours.add(hour);
        } while (end.isBefore(kickoff.plus(GAME_LENGTH)));
        return Optional.of(new Forecast(kickoff, retrievedAt,
                Math.round(most(hours, OpenMeteoClient.Hour::windKmh) / KMH_PER_MPH),
                Math.round(most(hours, OpenMeteoClient.Hour::gustKmh) / KMH_PER_MPH),
                tenth(hours.stream().mapToDouble(OpenMeteoClient.Hour::rainMm).sum()
                        / MM_PER_INCH),
                tenth(hours.stream().mapToDouble(OpenMeteoClient.Hour::snowCm).sum()
                        / CM_PER_INCH),
                Math.round(-most(hours, hour -> -hour.celsius()) * 9 / 5 + 32)));
    }

    /**
     * Returns only the weather bad enough to change how a game is played,
     * in words fit to show the user, by the name evidence gives it. Empty
     * when none is.
     */
    public Map<String, String> thatMatters() {
        Map<String, String> matters = new LinkedHashMap<>();
        if (windMph >= WIND_THAT_MATTERS_MPH) {
            matters.put("wind", gustMph > windMph
                    ? "%d mph wind, gusting to %d mph".formatted(windMph, gustMph)
                    : "%d mph wind".formatted(windMph));
        }
        if (rainInches >= RAIN_THAT_MATTERS_INCHES) {
            matters.put("rain", rainInches + " inches of rain during the game");
        }
        if (snowInches >= SNOW_THAT_MATTERS_INCHES) {
            matters.put("snow", snowInches + " inches of snow during the game");
        }
        if (coldestFahrenheit <= COLD_THAT_MATTERS_FAHRENHEIT) {
            matters.put("cold", "as cold as %d°F".formatted(coldestFahrenheit));
        }
        return matters;
    }

    private static double most(Collection<OpenMeteoClient.Hour> hours,
            ToDoubleFunction<OpenMeteoClient.Hour> figure) {
        return hours.stream().mapToDouble(figure).max().orElseThrow();
    }

    private static double tenth(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
