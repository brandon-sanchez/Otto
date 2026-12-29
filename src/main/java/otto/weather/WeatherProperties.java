package otto.weather;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param baseUrl the host of Open-Meteo's forecast API */
@ConfigurationProperties(prefix = "otto.weather")
public record WeatherProperties(String baseUrl) {
}
