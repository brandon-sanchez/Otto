package otto.analytics;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import otto.advice.EvidenceItem;
import otto.matchup.PersonnelEstimates;
import otto.matchup.PersonnelEstimates.Estimate;
import otto.matchup.PersonnelWords;
import otto.matchup.Position;
import otto.nflverse.FeedId;
import otto.nflverse.NflverseStore;
import otto.nflverse.PlayerUsage;

@Component
final class PersonnelFactProvider implements FactProvider {

    private static final List<FeedId> FEEDS = List.of(FeedId.SNAP_COUNTS, FeedId.SCHEDULE);

    @Override
    public List<PlayerFact> about(Subject subject) {
        if (subject.position() == Position.QB) {
            return List.of();
        }
        if (subject.team() == null) {
            return List.of(unknown("he has no NFL team"));
        }
        return List.of(switch (subject.season()) {
            case Subject.Season.NoGames none -> unknown(none.reason());
            case Subject.Season.Played played -> fact(subject, played.games());
        });
    }

    private static PlayerFact fact(Subject subject, List<PlayerUsage.Game> games) {
        Optional<PersonnelEstimates> personnel = subject.sources().personnel();
        if (personnel.isEmpty()) {
            return unknown("Otto has no snap counts stored that include fullbacks");
        }
        return switch (personnel.get().over(subject.team(), subject.position(), games)) {
            case Estimate.Hidden hidden -> unknown(hidden.reason());
            case Estimate.Shown shown -> {
                Map<String, String> facts = new LinkedHashMap<>(PersonnelWords.facts(shown));
                facts.put("subject", subject.name());
                facts.put("team", subject.team());
                yield new PlayerFact.Known(PlayerFact.Kind.ESTIMATE, new EvidenceItem(
                        "personnel-" + subject.playerId(), NflverseStore.source(FEEDS),
                        subject.sources().store().newestPublished(FEEDS), subject.now(),
                        "Otto's estimate of his team's personnel groupings this season", facts));
            }
        };
    }

    private static PlayerFact unknown(String reason) {
        return new PlayerFact.Unknown(PlayerFact.Kind.ESTIMATE, PersonnelWords.UNKNOWN_FACT, reason);
    }
}
