package otto.events;

public enum EventType {
    PLAYER_STATUS_CHANGE,
    SNAPSHOT_DIFF,
    /** A Watchlist move no Snapshot carries: a national trend, a projection. */
    WATCHLIST_MOVE,
    /**
     * Nothing records this: outages go to the operator. Stored Event Logs
     * still hold it, and reading them needs the name.
     */
    SOURCE_UNAVAILABLE,
    ALERT_SENT,
    USER_ACTION,
    VERIFIED,
    NOTE_SENT
}
