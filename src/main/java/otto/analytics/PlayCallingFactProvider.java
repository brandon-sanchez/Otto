package otto.analytics;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import org.springframework.stereotype.Component;

import otto.advice.EvidenceItem;
import otto.matchup.LeaguePlays;
import otto.matchup.RankWords;
import otto.matchup.Rate;
import otto.matchup.TeamPlays;
import otto.matchup.WeekSpan;
import otto.nflverse.FeedId;
import otto.nflverse.FtnCharting.Formation;
import otto.nflverse.NflverseStore;

@Component
final class PlayCallingFactProvider implements FactProvider {

    private static final List<FeedId> FEEDS = List.of(FeedId.FTN_CHARTING, FeedId.PLAY_BY_PLAY);

    @Override
    public List<PlayerFact> about(Subject subject) {
        if (subject.team() == null) {
            return List.of(gap(MatchupFactProvider.NO_TEAM));
        }
        Optional<LeaguePlays> league = subject.sources().plays(WeekSpan.SEASON);
        return List.of(league.map(plays -> plays.offenses().get(subject.team()))
                .filter(offense -> offense.motion().of() > 0)
                .<PlayerFact>map(offense -> new PlayerFact.Known(PlayerFact.Kind.FTN_CHARTING,
                        item(subject, offense, league.get())))
                .orElseGet(() -> gap("Otto has no FTN charting stored for his team this season")));
    }

    private static PlayerFact gap(String reason) {
        return new PlayerFact.Unknown(PlayerFact.Kind.FTN_CHARTING, "teamPlayCalling", reason);
    }

    private static EvidenceItem item(Subject subject, TeamPlays offense, LeaguePlays league) {
        TeamPlays everyone = league.league();
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("team", subject.team());
        facts.put("motion", tendency(offense, everyone, TeamPlays::motion, "plays"));
        facts.put("shotgun", tendency(offense, everyone,
                plays -> plays.formation(Formation.SHOTGUN), "plays"));
        facts.put("runPassOptions", tendency(offense, everyone, TeamPlays::runPassOptions,
                "plays"));
        facts.put("playAction", tendency(offense, everyone, TeamPlays::playAction, "dropbacks"));
        facts.put("gamesCharted", "%d of %d".formatted(offense.gamesCharted().count(),
                offense.gamesCharted().of()));
        facts.put("weeks", RankWords.weeks(league.weeks()));
        return new EvidenceItem("play-calling-" + subject.playerId(), NflverseStore.source(FEEDS),
                subject.sources().store().newestPublished(FEEDS), subject.now(),
                "how his team likes to run its offense this season", facts);
    }

    private static String tendency(TeamPlays offense, TeamPlays league,
            Function<TeamPlays, Rate> rate, String unit) {
        return "%s, league %s".formatted(RankWords.rate(rate.apply(offense), unit),
                RankWords.percent(rate.apply(league).value().orElseThrow()));
    }
}
