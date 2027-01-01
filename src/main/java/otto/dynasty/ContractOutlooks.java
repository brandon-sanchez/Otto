package otto.dynasty;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import otto.directory.DirectoryPlayer;
import otto.nflverse.Contracts;
import otto.nflverse.NflverseStore;
import otto.research.PlayerResearch;
import otto.research.ResearchCache;

/** Reads a player's contract and the news about his future. */
@Component
class ContractOutlooks {

    private final NflverseStore nflverse;
    private final ResearchCache research;
    private final Clock clock;

    ContractOutlooks(NflverseStore nflverse, ResearchCache research, Clock clock) {
        this.nflverse = nflverse;
        this.research = research;
        this.clock = clock;
    }

    /**
     * Side effects: one Sleeper news request, and a research cache write
     * when the feed held something new.
     *
     * @return empty while no contracts are stored
     */
    Optional<ContractOutlook> read(DirectoryPlayer player) {
        return nflverse.contracts().map(contracts -> outlook(player, contracts));
    }

    private ContractOutlook outlook(DirectoryPlayer player, Contracts contracts) {
        Instant now = clock.instant();
        NflYear year = NflYear.at(now);
        Optional<Contracts.Deal> deal = nflverse.playerIds()
                .flatMap(ids -> ids.gsisFor(player.playerId())).flatMap(contracts::of)
                .filter(held -> held.through() >= year.season());
        PlayerResearch news = research.refresh(player.playerId()).research();
        return new ContractOutlook(player, deal, PlayerNews.of(news, player.fullName(), now),
                player.health().rulesOutPlaying() ? SeasonInjury.in(news, player, now)
                        : Optional.empty(), year,
                false);
    }
}
