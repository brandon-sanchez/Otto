package otto.analytics;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import otto.advice.EvidenceItem;
import otto.matchup.MatchupFacts;
import otto.nflverse.Schedule;
import otto.weather.Forecast;
import otto.weather.GameWeather;

@Component
final class GameFactProvider implements FactProvider {

    private final GameWeather weather;

    GameFactProvider(GameWeather weather) {
        this.weather = weather;
    }

    @Override
    public List<PlayerFact> about(Subject subject) {
        return about(subject.playerId(), subject.team(), subject.matchups(), subject.now());
    }

    /** Works for every position, because it reads only his team's game. */
    List<PlayerFact> about(String playerId, String team, MatchupFacts.Week matchups,
            Instant now) {
        PlayerFact line = matchups.bettingLine(playerId, team)
                .<PlayerFact>map(item -> new PlayerFact.Known(PlayerFact.Kind.GAME, item))
                .orElseGet(() -> new PlayerFact.Unknown(PlayerFact.Kind.GAME,
                        noLine(team, matchups, now)));
        return Stream.concat(Stream.of(line), Optional.ofNullable(team).flatMap(matchups::game)
                .filter(game -> !game.started(now))
                .flatMap(game -> weather(playerId, game, now)).stream()).toList();
    }

    /** Empty when the weather is known and changes nothing, so the evidence stays short. */
    private Optional<PlayerFact> weather(String playerId, Schedule.Game game, Instant now) {
        return switch (weather.of(game, now)) {
            case GameWeather.Outlook.Indoors _ -> Optional.empty();
            case GameWeather.Outlook.Unknown unknown -> Optional.of(new PlayerFact.Unknown(
                    PlayerFact.Kind.WEATHER, unknown.reason()));
            case GameWeather.Outlook.Known(Forecast forecast) ->
                    Optional.of(forecast.thatMatters())
                            .filter(matters -> !matters.isEmpty())
                            .map(matters -> new PlayerFact.Known(PlayerFact.Kind.WEATHER,
                                    new EvidenceItem("game-weather-" + playerId,
                                            GameWeather.SOURCE, Optional.empty(),
                                            forecast.retrievedAt(),
                                            "the weather forecast for his team's game; wind, "
                                                    + "heavy rain and snow hurt passing and "
                                                    + "kicking most", matters)));
        };
    }

    private static String noLine(String team, MatchupFacts.Week matchups, Instant now) {
        if (team == null) {
            return MatchupFactProvider.NO_TEAM;
        }
        Optional<Schedule.Game> game = matchups.game(team);
        if (game.isEmpty()) {
            return "Otto can't see a game for his team this week";
        }
        return game.get().started(now) ? "his team's game has started, so its line is history"
                : "no betting line is posted for his team's game";
    }
}
