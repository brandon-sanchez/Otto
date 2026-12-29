package otto.analytics;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import otto.matchup.MatchupFacts;
import otto.nflverse.Schedule;

@Component
final class GameFactProvider implements FactProvider {

    @Override
    public List<PlayerFact> about(Subject subject) {
        return about(subject.playerId(), subject.team(), subject.matchups(), subject.now());
    }

    /** Works for every position, because it reads only his team's game. */
    List<PlayerFact> about(String playerId, String team, MatchupFacts.Week matchups,
            Instant now) {
        return List.of(matchups.bettingLine(playerId, team)
                .<PlayerFact>map(item -> new PlayerFact.Known(PlayerFact.Kind.GAME, item))
                .orElseGet(() -> new PlayerFact.Unknown(PlayerFact.Kind.GAME,
                        noLine(team, matchups, now))));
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
