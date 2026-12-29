package otto.weather;

import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Local stand-in for the game-weather EventBridge schedule. */
@Component
@Profile("local")
class LocalGameWeatherJob {

    private final GameWeatherRefresh refresh;

    LocalGameWeatherJob(GameWeatherRefresh refresh) {
        this.refresh = refresh;
    }

    @Scheduled(fixedDelayString = "PT1H")
    void hourlyRefresh() {
        refresh.refresh();
    }
}
