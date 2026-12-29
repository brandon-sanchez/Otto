package otto.board;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import otto.advice.EvidenceItem;
import otto.analytics.PlayerAnalytics;
import otto.analytics.PlayerFact;
import otto.directory.DirectoryPlayer;

/** The {@link PlayerAnalytics} facts no other lane gives a candidate. */
@Component
@Order(7)
class AnalyticsLane implements EvidenceLane {

    private static final Set<PlayerFact.Kind> NOT_IN_ANOTHER_LANE = EnumSet.of(
            PlayerFact.Kind.TREND, PlayerFact.Kind.ESTIMATE, PlayerFact.Kind.EFFICIENCY,
            PlayerFact.Kind.EXPECTED_POINTS);

    private final PlayerAnalytics analytics;

    AnalyticsLane(PlayerAnalytics analytics) {
        this.analytics = analytics;
    }

    @Override
    public String name() {
        return "AnalyticsLane";
    }

    @Override
    public Read read(Inputs inputs) {
        PlayerAnalytics.Week week = analytics.forWeek(inputs.league().week().weekNumber(),
                inputs.now());
        return new Read() {
            @Override
            public List<EvidenceItem> evidence(DirectoryPlayer player) {
                return week.evidenceAbout(player.playerId(), player.fullName(),
                        player.position(), player.team(), NOT_IN_ANOTHER_LANE);
            }

            @Override
            public List<String> gaps() {
                return List.of();
            }
        };
    }
}
