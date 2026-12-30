package otto.odds;

import otto.sleeper.SleeperAdapter.TeamRecord;

/**
 * Where a team stands against the playoff line by wins, then points.
 *
 * @param seed 1 for first in the league
 * @param inASpot whether it holds one of the playoff spots
 * @param games its lead over the first team out when it holds a spot, or
 *        minus how far it is behind the last team in when it doesn't,
 *        with a tie counted as half a win
 * @param gamesLeft the regular-season games it still has to play
 */
public record Standing(TeamRecord record, int seed, int teams, int playoffTeams,
        boolean inASpot, double games, int gamesLeft) {
}
