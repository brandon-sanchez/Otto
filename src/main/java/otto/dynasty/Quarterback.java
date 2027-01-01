package otto.dynasty;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.Optional;

import org.springframework.stereotype.Component;

import otto.nflverse.DepthCharts;
import otto.nflverse.NflverseStore;
import otto.nflverse.Players;
import otto.research.ResearchCache;

/**
 * The quarterback a receiver depends on, when he is old enough that he
 * might not be back.
 *
 * @param retiring a report that he might retire, empty when there is none
 */
record Quarterback(String name, Optional<Report> retiring) {

    /** The age from which a starting quarterback's next season isn't a given. */
    private static final int LATE_CAREER = 36;

    @Component
    static class Finder {

        private final NflverseStore nflverse;
        private final ResearchCache research;
        private final Clock clock;

        Finder(NflverseStore nflverse, ResearchCache research, Clock clock) {
            this.nflverse = nflverse;
            this.research = research;
            this.clock = clock;
        }

        /**
         * Returns the team's first quarterback when he is
         * {@value #LATE_CAREER} or older.
         *
         * <p>Side effects: one Sleeper news request for him, and a research
         * cache write when the feed held something new.
         */
        Optional<Quarterback> late(String team) {
            LocalDate today = NflYear.at(clock.instant()).today();
            return nflverse.depthCharts().stream().flatMap(charts -> charts.rows().stream())
                    .filter(spot -> "QB".equals(spot.position()) && spot.team().equals(team))
                    .min(Comparator.comparingInt(DepthCharts.Spot::rank))
                    .filter(spot -> nflverse.players().stream().map(Players::rows)
                            .flatMap(rows -> rows.stream())
                            .filter(player -> spot.gsisId().equals(player.gsisId()))
                            .anyMatch(player -> player.ageOn(today).orElse(0) >= LATE_CAREER))
                    .map(spot -> new Quarterback(spot.player(), nflverse.playerIds()
                            .flatMap(ids -> ids.sleeperForGsis(spot.gsisId()))
                            .map(id -> PlayerNews.of(research.refresh(id).research(),
                                    spot.player(), clock.instant()))
                            .flatMap(PlayerNews::retiring)));
        }
    }
}
