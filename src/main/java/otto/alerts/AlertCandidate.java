package otto.alerts;

import java.util.Map;

import otto.settings.Trigger;

/**
 * One detected problem that may become an Alert. The key dedups
 * through the Event Log; the playerId groups problems about the same
 * player into one outbound message and ties the candidate to that
 * player's game lock.
 */
public record AlertCandidate(
        Source source,
        String key,
        String playerId,
        String team,
        Recommendation recommendation,
        Map<String, String> facts) {

    /**
     * What produced the candidate. Transitions, trades, drops and
     * Watchlist hits are Snapshot Diff driven and fire once; legality
     * and edge problems are recomputed from current state on every
     * Check.
     *
     * A trade, a drop and a Watchlist hit are league news: they report
     * what somebody else did, so they carry no lineup Recommendation
     * and never take part in the Lock Ladder.
     *
     * Each source names the trigger the user can switch off and the
     * class a Mute can silence, so both mappings live here and nowhere
     * else. Two sources may share one trigger - a trade and a drop are
     * both league activity - while keeping mute classes of their own,
     * because the user may well want the trades and not the drops.
     */
    public enum Source {

        TRANSITION(Trigger.STATUS_TRANSITION, "class:transition", true),
        /**
         * A healthy player's role may have slipped. It is a player
         * decision like a status change, so the same trigger switches
         * both off, while a Mute can silence role slips alone.
         */
        ROLE_SLIP(Trigger.STATUS_TRANSITION, "class:role-slip", true),
        /**
         * An NFL trade or injury that changes what to do with the user's
         * team, or a starter in doubt whom only a free agent could replace.
         * The switch for status changes covers it, and a Mute can silence it
         * alone.
         */
        ROSTER_MOVE(Trigger.STATUS_TRANSITION, "class:roster-move", true),
        LEGALITY(Trigger.LINEUP_LEGALITY, "class:legality", false),
        EDGE(Trigger.BENCH_EDGE, "class:edge", false),
        WATCHLIST(Trigger.WATCHLIST, "class:watchlist", true),
        /** A trade between managers in the league. */
        TRADE(Trigger.LEAGUE_ACTIVITY, "class:trade", false),
        /**
         * A Commissioner Edit that moved players from one roster to
         * another, which needed nobody's consent. It is the same news as a
         * trade by another route, so the trade mute class covers it too.
         */
        COMMISSIONER_EDIT(Trigger.LEAGUE_ACTIVITY, "class:trade", false),
        DROP(Trigger.LEAGUE_ACTIVITY, "class:drop", true);

        private final Trigger trigger;
        private final String muteClass;
        private final boolean aboutOnePlayersNews;

        Source(Trigger trigger, String muteClass, boolean aboutOnePlayersNews) {
            this.trigger = trigger;
            this.muteClass = muteClass;
            this.aboutOnePlayersNews = aboutOnePlayersNews;
        }

        public Trigger trigger() {
            return trigger;
        }

        public String muteClass() {
            return muteClass;
        }

        /**
         * True when the message is news about one player rather than a
         * problem with the lineup. A Mute on that player silences it.
         */
        public boolean aboutOnePlayersNews() {
            return aboutOnePlayersNews;
        }
    }
}
