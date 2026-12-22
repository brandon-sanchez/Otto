package otto.analytics;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import otto.advice.EvidenceItem;
import otto.matchup.MatchupFacts;
import otto.matchup.PlayerStat;
import otto.matchup.Position;
import otto.nflverse.NflverseStore;

@Component
final class MatchupFactProvider implements FactProvider {

    @Override
    public List<PlayerFact> about(Subject subject) {
        NflverseStore store = subject.sources().store();
        List<PlayerFact> facts = new ArrayList<>();
        List<EvidenceItem> role = on(subject, MatchupFacts.Topic.ROLE);
        facts.addAll(known(PlayerFact.Kind.USAGE, role));
        if (role.isEmpty()) {
            facts.add(new PlayerFact.Unknown(PlayerFact.Kind.USAGE, "usageRanks",
                    "no stored stats rank his share of the work"));
        }
        if (subject.position() != Position.QB) {
            facts.addAll(knownOr(PlayerFact.Kind.EFFICIENCY,
                    subject.matchups().ranks(subject.playerId(), subject.name(),
                            subject.position().name(), subject.team(), subject.position()
                                    == Position.RB
                                            ? List.of(PlayerStat.YARDS_PER_CARRY,
                                                    PlayerStat.YARDS_PER_TARGET)
                                            : List.of(PlayerStat.YARDS_PER_TARGET)),
                    "no stored stats rank his yards per touch"));
        }
        facts.addAll(knownOr(PlayerFact.Kind.NEXT_GEN, on(subject, MatchupFacts.Topic.NEXT_GEN),
                store.nextGenStats(subject.position().nextGenKind()).isEmpty()
                        ? "Otto has no Next Gen Stats stored"
                        : "Next Gen Stats lists only players who clear its qualifying minimum, "
                                + "and he isn't listed"));
        facts.addAll(knownOr(PlayerFact.Kind.MATCHUP, on(subject, MatchupFacts.Topic.OPPONENT),
                "Otto can't see who his team plays this week"));
        if (store.defenseVersusPosition().isEmpty()) {
            facts.add(new PlayerFact.Unknown(PlayerFact.Kind.MATCHUP, "defenseRanks",
                    "Otto has no defense-versus-position table stored"));
        }
        facts.addAll(knownOr(PlayerFact.Kind.SCHEDULE,
                on(subject, MatchupFacts.Topic.REST_OF_SEASON),
                "Otto can't rate his team's remaining schedule"));
        return facts;
    }

    private static List<EvidenceItem> on(Subject subject, MatchupFacts.Topic topic) {
        return subject.matchups().about(subject.playerId(), subject.name(),
                subject.position().name(), subject.team(), topic);
    }

    private static List<PlayerFact> known(PlayerFact.Kind kind, List<EvidenceItem> items) {
        return items.stream().<PlayerFact>map(item -> new PlayerFact.Known(kind, item)).toList();
    }

    private static List<PlayerFact> knownOr(PlayerFact.Kind kind, List<EvidenceItem> items,
            String missing) {
        return items.isEmpty() ? List.of(new PlayerFact.Unknown(kind, missing))
                : known(kind, items);
    }
}
