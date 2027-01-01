package otto.recap;

/**
 * A touchdown a penalty took back from a fantasy team.
 *
 * @param starter who scored it, or who threw it when the scorer isn't on the team
 * @param passer true when {@code starter} threw it
 * @param points what the team would have got from it, less what still counted
 */
public record LostTouchdown(FantasyStarter starter, boolean passer, double points) {
}
