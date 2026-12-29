package otto.analytics;

import java.time.Instant;
import java.util.List;

import otto.matchup.MatchupFacts;
import otto.matchup.MatchupSources;
import otto.matchup.Position;
import otto.nflverse.PlayerUsage;

/** @param team his NFL team in Sleeper's codes, or null for a free agent */
record Subject(String playerId, String name, Position position, String team, Season season,
        MatchupFacts.Week matchups, MatchupSources sources, Instant now) {

    sealed interface Season {

        /** @param games oldest first, at least one */
        record Played(String year, boolean priorSeasonFinal, List<PlayerUsage.Game> games)
                implements Season {
        }

        record NoGames(String reason) implements Season {
        }
    }
}
