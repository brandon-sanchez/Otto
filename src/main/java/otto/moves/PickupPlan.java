package otto.moves;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import otto.lineup.LineupSwap;
import otto.moves.Backfill.Rival;
import otto.moves.Backfill.ThisWeek;
import otto.moves.Backfill.ThisWeek.HoldPickup;
import otto.moves.Backfill.ThisWeek.Moved;
import otto.moves.Backfill.ThisWeek.Spot;
import otto.moves.Backfill.ThisWeek.StartBenchPlayer;
import otto.moves.Backfill.ThisWeek.StartPickup;
import otto.moves.Backfill.ThisWeek.StartPickupOver;
import otto.snapshot.RosterSnapshot;

/**
 * Who plays this week when a free agent joins the user's team.
 *
 * @param against the user's own player the free agent was weighed against
 * @param settled the swap for the free agent that projections alone would
 *        ask for, which the message decides either way
 * @param starts the rostered player the message starts
 * @param fills the starting slot the message fills
 * @param uses the user's players whose place in the lineup is now settled
 */
record PickupPlan(ThisWeek thisWeek, Optional<Rival> against, Optional<LineupSwap> settled,
        Optional<String> starts, OptionalInt fills, List<String> uses) {

    private static final PickupPlan HOLD = new PickupPlan(new HoldPickup(), Optional.empty(),
            Optional.empty(), Optional.empty(), OptionalInt.empty(), List.of());

    boolean startsPickup() {
        return thisWeek instanceof StartPickup || thisWeek instanceof StartPickupOver;
    }

    /** What a free agent brings to one week, and the least he has to win by to start. */
    record Pickup(String playerId, String position, double projected, boolean gameStarted,
            double margin) {

        private boolean canStart() {
            return !gameStarted && projected >= margin;
        }

        private boolean beats(Rival own) {
            return projected - own.projected() >= margin
                    && own.recentAverage().orElse(own.projected()) < projected;
        }
    }

    static PickupPlan of(Pickup pickup, String hurt, RosterSnapshot roster, LineupImpact impact,
            Map<String, List<Double>> recentPoints) {
        Lineup lineup = new Lineup(roster, impact, recentPoints);
        OptionalInt open = impact.openSlot(hurt, pickup.position());
        return open.isPresent() ? filling(open.getAsInt(), pickup, lineup)
                : replacing(pickup, lineup);
    }

    private static PickupPlan filling(int open, Pickup pickup, Lineup lineup) {
        Spot spot = new Spot(lineup.impact().occupant(open).map(lineup::name),
                lineup.impact().slot(open));
        Optional<LineupImpact.Cover> cover = lineup.impact().cover(open);
        Optional<Rival> own = cover.map(LineupImpact.Cover::playerId).map(lineup::rival);
        if (pickup.canStart() && own.map(pickup::beats).orElse(true)) {
            return new PickupPlan(new StartPickup(spot), own, Optional.empty(), Optional.empty(),
                    OptionalInt.of(open), List.of());
        }
        return cover.map(bench -> {
            Optional<Moved> moved = bench.shift().map(shift -> new Moved(
                    lineup.name(shift.starter()), shift.to()));
            List<String> uses = bench.shift().map(shift -> List.of(bench.playerId(),
                    shift.starter())).orElse(List.of(bench.playerId()));
            return new PickupPlan(new StartBenchPlayer(own.orElseThrow(), bench.slot(), moved,
                    spot), own, settled(pickup, bench.playerId(), own.get()),
                    Optional.of(bench.playerId()), OptionalInt.of(open), uses);
        }).orElse(HOLD);
    }

    private static PickupPlan replacing(Pickup pickup, Lineup lineup) {
        OptionalInt weakest = lineup.impact().weakestSlotFor(pickup.position());
        if (!pickup.canStart() || weakest.isEmpty()) {
            return HOLD;
        }
        String starterId = lineup.impact().occupant(weakest.getAsInt()).orElseThrow();
        Rival starter = lineup.rival(starterId);
        Optional<LineupSwap> settled = settled(pickup, starterId, starter);
        boolean best = pickup.beats(starter) && lineup.impact().cover(weakest.getAsInt())
                .map(LineupImpact.Cover::playerId).map(lineup::rival).map(pickup::beats)
                .orElse(true);
        return best
                ? new PickupPlan(new StartPickupOver(starter.player()), Optional.of(starter),
                        settled, Optional.empty(), OptionalInt.empty(), List.of(starterId))
                : new PickupPlan(new HoldPickup(), Optional.empty(), settled, Optional.empty(),
                        OptionalInt.empty(), List.of());
    }

    /** Returns the swap projections alone would ask for, empty when they wouldn't. */
    private static Optional<LineupSwap> settled(Pickup pickup, String ownId, Rival own) {
        double gain = pickup.projected() - own.projected();
        return gain < pickup.margin() ? Optional.empty()
                : Optional.of(new LineupSwap(pickup.playerId(), ownId, gain));
    }

    private record Lineup(RosterSnapshot roster, LineupImpact impact,
            Map<String, List<Double>> recentPoints) {

        String name(String playerId) {
            return roster.playerNames().getOrDefault(playerId, playerId);
        }

        Rival rival(String playerId) {
            return new Rival(name(playerId), roster.playerPositions().getOrDefault(playerId, ""),
                    impact.points(playerId).orElseThrow(),
                    recentPoints.getOrDefault(playerId, List.of()));
        }
    }
}
