package otto.injuries;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

import org.springframework.stereotype.Component;

import otto.directory.DirectoryPlayer;
import otto.directory.PlayerDirectoryStore;
import otto.injuries.Doubt.Chance;
import otto.nflverse.InjuryReports;
import otto.nflverse.InjuryReports.GameStatus;
import otto.nflverse.InjuryReports.Practice;
import otto.nflverse.NflverseStore;
import otto.research.ResearchCache;
import otto.research.TeamInjuryListing;

/**
 * Reads how likely a Questionable player is to play from his team's final
 * injury report of the week: the team's own site first, because nflverse's
 * copy can be a day behind it.
 */
@Component
class Doubts {

    private final NflverseStore nflverse;
    private final ResearchCache research;
    private final PlayerDirectoryStore directory;

    Doubts(NflverseStore nflverse, ResearchCache research, PlayerDirectoryStore directory) {
        this.nflverse = nflverse;
        this.research = research;
        this.directory = directory;
    }

    private record Report(Optional<String> injury, Optional<Practice> practice) {
    }

    /**
     * Returns what is known about a player Sleeper lists as Questionable.
     *
     * <p>Side effects: storage reads of the nflverse files, the Player
     * Directory and his cached research.
     *
     * @param week the regular-season week he is Questionable for
     */
    Doubt about(String playerId, String name, String team, int week) {
        Optional<String> gsisId = nflverse.playerIds().flatMap(ids -> ids.gsisFor(playerId));
        Optional<Report> report = fromHisTeam(playerId, team, week)
                .or(() -> gsisId.flatMap(id -> fromNflverse(id, team, week)));
        Optional<String> injury = report.flatMap(Report::injury)
                .or(() -> directory.read().map(held -> held.players().get(playerId))
                        .flatMap(DirectoryPlayer::injury))
                .flatMap(InjuryNames::bodyPart)
                .map(InjuryNames::withArticle);
        boolean inFull = report.flatMap(Report::practice).filter(Practice.FULL::equals)
                .isPresent();
        return new Doubt(playerId, name, team, injury, inFull,
                report.map(held -> chance(held, gsisId, week))
                        .orElseGet(Chance.NoFinalReport::new));
    }

    private Chance chance(Report report, Optional<String> gsisId, int week) {
        OptionalDouble average = gsisId
                .map(id -> SeasonForm.pointsPerGame(nflverse, id, week))
                .orElse(OptionalDouble.empty());
        return report.practice().isEmpty() || average.isEmpty() ? new Chance.TooLittleToGoOn()
                : new Chance.Known(PlayOdds.of(report.practice().get(), average.getAsDouble()));
    }

    private Optional<Report> fromHisTeam(String playerId, String team, int week) {
        return TeamInjuryListing.questionable(research.read(playerId), team, week)
                .map(listing -> new Report(listing.injury(), listing.lastPractice()));
    }

    private Optional<Report> fromNflverse(String gsisId, String team, int week) {
        return nflverse.injuryReports().map(InjuryReports::rows).stream()
                .flatMap(List::stream)
                .filter(row -> row.week() == week && row.gsisId().equals(gsisId)
                        && row.team().equals(team) && row.status() == GameStatus.QUESTIONABLE)
                .map(row -> new Report(Optional.ofNullable(row.injury()),
                        Optional.ofNullable(row.practice())))
                .findFirst();
    }
}
