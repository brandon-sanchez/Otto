package otto.harness;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;

import otto.storage.OttoJson;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;

/**
 * Open-Meteo's forecast answers, in the shape its documentation shows: one
 * object for one place, a list for several, and a column for each figure.
 */
public final class OpenMeteoStubs {

    public static final String FORECAST_PATH = "/v1/forecast";

    private static final Map<String, String> UNITS = Map.of("temperature_2m", "°C",
            "wind_speed_10m", "km/h", "wind_gusts_10m", "km/h", "rain", "mm", "showers", "mm",
            "snowfall", "cm");

    private OpenMeteoStubs() {
    }

    /** One place's three days, mild until a test says otherwise. */
    public static final class Place {

        private final Map<String, Map<Instant, Double>> changed = new HashMap<>();

        /** Sets one figure for each given hour; null leaves the hour blank. */
        public Place with(String figure, Double value, String... hours) {
            Arrays.stream(hours).forEach(hour -> changed
                    .computeIfAbsent(figure, _ -> new HashMap<>())
                    .put(Instant.parse(hour), value));
            return this;
        }

        private ObjectNode json(Instant firstHour) {
            ObjectNode place = OttoJson.MAPPER.createObjectNode()
                    .put("latitude", 40.81).put("longitude", -74.07).put("elevation", 3.0)
                    .put("generationtime_ms", 0.12).put("utc_offset_seconds", 0)
                    .put("timezone", "GMT").put("timezone_abbreviation", "GMT");
            ObjectNode units = place.putObject("hourly_units").put("time", "unixtime");
            UNITS.forEach(units::put);
            ObjectNode hourly = place.putObject("hourly");
            ArrayNode time = hourly.putArray("time");
            for (int hour = 0; hour < 72; hour++) {
                time.add(firstHour.plus(hour, ChronoUnit.HOURS).getEpochSecond());
            }
            for (String figure : UNITS.keySet()) {
                double mild = figure.equals("temperature_2m") ? 20
                        : figure.startsWith("wind") ? 10 : 0;
                Map<Instant, Double> set = changed.getOrDefault(figure, Map.of());
                ArrayNode values = hourly.putArray(figure);
                for (int hour = 0; hour < 72; hour++) {
                    Instant at = firstHour.plus(hour, ChronoUnit.HOURS);
                    values.add(set.containsKey(at) ? set.get(at) : Double.valueOf(mild));
                }
            }
            return place;
        }
    }

    /** Answers with one forecast per place, from midnight UTC of the day of {@code now}. */
    public static void forecasts(WireMockServer openMeteo, Instant now, List<Place> places) {
        Instant firstHour = now.truncatedTo(ChronoUnit.DAYS);
        List<ObjectNode> answers = places.stream().map(place -> place.json(firstHour)).toList();
        answer(openMeteo, 200, (answers.size() == 1 ? answers.getFirst()
                : OttoJson.MAPPER.valueToTree(answers)).toString());
    }

    public static void answer(WireMockServer openMeteo, int status, String body) {
        openMeteo.stubFor(get(urlPathEqualTo(FORECAST_PATH)).willReturn(aResponse()
                .withStatus(status).withHeader("Content-Type", "application/json")
                .withBody(body)));
    }
}
