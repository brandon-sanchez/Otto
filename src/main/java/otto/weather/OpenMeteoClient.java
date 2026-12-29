package otto.weather;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import otto.http.OutboundHttp;
import otto.sleeper.SourceResult;
import otto.storage.OttoJson;

/**
 * The wire to Open-Meteo's free forecast API, which allows non-commercial
 * use and asks for credit. Every failure becomes a typed
 * {@link SourceResult.Unavailable}; nothing here throws.
 */
@Component
class OpenMeteoClient {

    static final String SOURCE = "open-meteo";

    /** The scheduled function runs one job at a time, so a slow answer would hold up the Check. */
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    /** Today and the two days after it in UTC, which hold any game a day ahead to its end. */
    private static final int FORECAST_DAYS = 3;

    private static final Map<String, String> UNITS = Map.of(
            "temperature_2m", "°C",
            "wind_speed_10m", "km/h",
            "wind_gusts_10m", "km/h",
            "rain", "mm",
            "showers", "mm",
            "snowfall", "cm");

    private final RestClient http;

    OpenMeteoClient(WeatherProperties properties) {
        this.http = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(OutboundHttp.requestFactory(READ_TIMEOUT))
                .build();
    }

    /**
     * One hour at one place.
     *
     * @param windKmh the sustained wind at the end of the hour
     * @param gustKmh the hour's strongest gust
     * @param rainMm rain and showers through the hour
     * @param snowCm snow through the hour
     * @param celsius the temperature at the end of the hour
     */
    record Hour(double windKmh, double gustKmh, double rainMm, double snowCm, double celsius) {
    }

    /**
     * Reads the hourly forecast for several places at once.
     *
     * <p>Side effect: one HTTP request to Open-Meteo.
     *
     * @return each place's hours by the time they end, in the order asked;
     *         an hour with a missing figure is left out
     */
    SourceResult<List<Map<Instant, Hour>>> hourly(List<Venues.Exposure.Outdoors> places) {
        try {
            byte[] body = http.get()
                    .uri(uri -> uri.path("/v1/forecast")
                            .queryParam("latitude", joined(places,
                                    Venues.Exposure.Outdoors::latitude))
                            .queryParam("longitude", joined(places,
                                    Venues.Exposure.Outdoors::longitude))
                            .queryParam("hourly", "temperature_2m,wind_speed_10m,"
                                    + "wind_gusts_10m,rain,showers,snowfall")
                            .queryParam("timeformat", "unixtime")
                            .queryParam("forecast_days", FORECAST_DAYS)
                            .build())
                    .retrieve()
                    .body(byte[].class);
            JsonNode answer = OttoJson.MAPPER.readTree(body);
            List<JsonNode> forecasts = new ArrayList<>();
            if (answer.isArray()) {
                answer.forEach(forecasts::add);
            } else {
                forecasts.add(answer);
            }
            if (forecasts.size() != places.size()) {
                throw new IllegalStateException("schema drift: %d forecasts for %d places"
                        .formatted(forecasts.size(), places.size()));
            }
            return new SourceResult.Ok<>(forecasts.stream().map(OpenMeteoClient::hours).toList(),
                    SOURCE);
        } catch (Exception e) {
            String reason = e.getMessage();
            return new SourceResult.Unavailable<>(SOURCE,
                    reason == null ? e.getClass().getSimpleName() : reason);
        }
    }

    private static String joined(List<Venues.Exposure.Outdoors> places,
            Function<Venues.Exposure.Outdoors, Double> degrees) {
        return places.stream().map(degrees).map(String::valueOf)
                .collect(Collectors.joining(","));
    }

    private static Map<Instant, Hour> hours(JsonNode forecast) {
        UNITS.forEach((figure, unit) -> {
            String sent = forecast.path("hourly_units").path(figure).asText();
            if (!unit.equals(sent)) {
                throw new IllegalStateException("schema drift: %s is in \"%s\", not %s"
                        .formatted(figure, sent, unit));
            }
        });
        JsonNode hourly = forecast.path("hourly");
        Map<Instant, Hour> hours = new LinkedHashMap<>();
        for (int index = 0; index < hourly.path("time").size(); index++) {
            int at = index;
            if (UNITS.keySet().stream().allMatch(figure ->
                    hourly.path(figure).path(at).isNumber())) {
                hours.put(Instant.ofEpochSecond(hourly.path("time").path(at).asLong()),
                        new Hour(hourly.path("wind_speed_10m").path(at).asDouble(),
                                hourly.path("wind_gusts_10m").path(at).asDouble(),
                                hourly.path("rain").path(at).asDouble()
                                        + hourly.path("showers").path(at).asDouble(),
                                hourly.path("snowfall").path(at).asDouble(),
                                hourly.path("temperature_2m").path(at).asDouble()));
            }
        }
        return hours;
    }
}
