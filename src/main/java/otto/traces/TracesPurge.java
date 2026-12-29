package otto.traces;

/** Deletes every trace of one user. */
public final class TracesPurge {

    private final TraceObjects objects;

    /** Purges the traces held in {@code objects}. */
    public TracesPurge(TraceObjects objects) {
        this.objects = objects;
    }

    /**
     * Deletes everything traced for one user. A save already in flight
     * when this runs can land after it and leave that one object, which
     * then expires with the rest.
     *
     * @throws IllegalArgumentException when the user id could reshape a
     *         key, before anything is deleted
     */
    public void deleteUser(String userId) {
        for (String root : TraceKeys.ROOTS) {
            objects.deleteAll(TraceKeys.userPrefix(root, userId));
        }
    }
}
