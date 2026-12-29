package otto.analytics;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import otto.advice.EvidenceItem;
import otto.matchup.Position;
import otto.matchup.RouteEstimates;
import otto.matchup.RouteEstimates.Estimate;
import otto.matchup.RouteWords;
import otto.nflverse.FeedId;
import otto.nflverse.NflverseStore;
import otto.nflverse.PlayerUsage;

@Component
final class RouteFactProvider implements FactProvider {

    private static final int LATEST_GAMES = 3;

    private static final List<FeedId> FEEDS = List.of(FeedId.SNAP_COUNTS, FeedId.PLAY_BY_PLAY,
            FeedId.WEEKLY_STATS);

    @Override
    public List<PlayerFact> about(Subject subject) {
        if (subject.position() == Position.QB) {
            return List.of();
        }
        return List.of(switch (subject.season()) {
            case Subject.Season.NoGames none -> unknown(none.reason());
            case Subject.Season.Played played -> fact(subject, played.games());
        });
    }

    private static PlayerFact fact(Subject subject, List<PlayerUsage.Game> games) {
        RouteEstimates routes = subject.sources().routes().orElseThrow();
        String gsisId = games.getFirst().gsisId();
        return switch (routes.over(gsisId, subject.position(), games)) {
            case Estimate.Hidden hidden -> unknown(hidden.reason());
            case Estimate.Shown season -> {
                Map<String, String> facts = new LinkedHashMap<>(RouteWords.facts(season));
                List<PlayerUsage.Game> latest = games.subList(
                        Math.max(0, games.size() - LATEST_GAMES), games.size());
                if (games.size() > 2 * LATEST_GAMES && routes.over(gsisId, subject.position(),
                        latest) instanceof Estimate.Shown lately) {
                    facts.put("routesInHisLastThreeGames", RouteWords.perGame(lately));
                }
                facts.put("subject", subject.name());
                yield new PlayerFact.Known(PlayerFact.Kind.ESTIMATE, new EvidenceItem(
                        "estimated-routes-" + subject.playerId(), NflverseStore.source(FEEDS),
                        subject.sources().store().newestPublished(FEEDS), subject.now(),
                        "Otto's estimate of the routes he runs this season", facts));
            }
        };
    }

    private static PlayerFact unknown(String reason) {
        return new PlayerFact.Unknown(PlayerFact.Kind.ESTIMATE, "estimatedRoutes", reason);
    }
}
