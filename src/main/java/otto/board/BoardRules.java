package otto.board;

import java.util.Map;
import java.util.Set;

import otto.advice.AdviceCheck;
import otto.decisions.DropRanking;
import otto.directory.DirectoryPlayer;
import otto.snapshot.RosterSnapshot;

/**
 * What one round's board is checked against besides its evidence and
 * the user's roster. The board's Decision Record keeps it, so a
 * recorded board can be checked again.
 *
 * @param candidates the screened pool, the only players the board may recommend
 * @param focus the positions the user asked this round to focus on;
 *        empty when he asked for no focus
 * @param activeRosterSpots how many players the league lets a team hold
 *        outside IR and the taxi squad
 */
record BoardRules(Map<String, DirectoryPlayer> candidates, Set<String> focus, BidPolicy bids,
        int activeRosterSpots, DropRanking drops) {

    /** The field of a board's recorded comparisons that holds its rules. */
    static final String RECORDED_AS = "boardRules";

    BoardForm form(AdviceCheck check, RosterSnapshot user) {
        return new BoardForm(check, candidates, focus,
                new BidCheck(bids, user, activeRosterSpots, candidates, drops));
    }
}
