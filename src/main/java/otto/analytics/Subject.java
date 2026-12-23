package otto.analytics;

import java.time.Instant;

import otto.matchup.MatchupFacts;
import otto.matchup.MatchupSources;
import otto.matchup.Position;

/** @param team his NFL team in Sleeper's codes, or null for a free agent */
record Subject(String playerId, String name, Position position, String team,
        MatchupFacts.Week matchups, MatchupSources sources, Instant now) {
}
