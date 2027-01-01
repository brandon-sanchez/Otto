package otto.draft;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import otto.directory.DirectoryPlayer;
import otto.lineup.PlayerPositions;
import otto.lineup.Slot;

/**
 * The starting spots a drafted team can't fill yet.
 *
 * @param mine the players the user has so far
 */
record OpenSpots(List<Slot> spots, List<DirectoryPlayer> mine) {

    /**
     * @param starting the league's starting spots
     * @param otherPositions the positions of his kickers and defenses
     */
    static OpenSpots of(List<Slot> starting, List<DirectoryPlayer> mine,
            List<String> otherPositions) {
        List<String> unused = new ArrayList<>(otherPositions);
        mine.forEach(player -> unused.add(player.position()));
        List<Slot> open = new ArrayList<>();
        narrowestFirst(starting)
                .forEach(slot -> unused.stream().filter(position -> takes(slot, position))
                        .findFirst().ifPresentOrElse(unused::remove, () -> open.add(slot)));
        return new OpenSpots(open, mine);
    }

    private static Stream<Slot> narrowestFirst(List<Slot> starting) {
        return starting.stream().filter(Slot::modelledExactly)
                .sorted(Comparator.comparingInt(slot -> slot.eligible().size()));
    }

    private static boolean takes(Slot slot, String position) {
        boolean quarterbackSpot = slot.dedicatedTo("QB");
        return quarterbackSpot ? "QB".equals(position) : slot.accepts(position);
    }

    /** Returns the offensive positions that fill an open spot. */
    List<Need> needs() {
        return PlayerPositions.SKILL.stream()
                .filter(position -> open(position) > 0)
                .map(position -> new Need(position, new Need.Reason.Unfilled(mine.stream()
                        .filter(player -> player.position().equals(position))
                        .map(DirectoryPlayer::fullName).toList(), open(position))))
                .toList();
    }

    /** Returns the kicker and defense spots still open. */
    Set<String> kickerAndDefense() {
        return spots.stream().map(Slot::name)
                .filter(name -> name.equals(PlayerPositions.KICKER)
                        || name.equals(PlayerPositions.DEFENSE))
                .collect(Collectors.toSet());
    }

    private int open(String position) {
        return (int) spots.stream().filter(slot -> takes(slot, position)).count();
    }
}
