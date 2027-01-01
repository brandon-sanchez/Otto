package otto.dynasty;

import java.time.Instant;
import java.util.Optional;

import otto.directory.DirectoryPlayer;
import otto.format.TelegramHtml;
import otto.matchup.TeamNames;
import otto.nflverse.Contracts;

import static otto.advice.CodeWritten.lastName;

/**
 * A player's contract and what the news says about his next season.
 *
 * @param deal the deal in force, empty for a free agent and for one the
 *        contract file doesn't know
 * @param seasonInjury the injury that ended his season, when the news says one did
 * @param contractsFrom when the contract file was last updated
 * @param calledInFull true when his surname alone could mean someone else
 *        in the same answer
 */
record ContractOutlook(DirectoryPlayer player, Optional<Contracts.Deal> deal, PlayerNews news,
        Optional<SeasonInjury> seasonInjury, NflYear year, Instant contractsFrom,
        boolean calledInFull) {

    boolean seasonOver() {
        return seasonInjury.isPresent();
    }

    String name() {
        return TelegramHtml.escape(player.fullName());
    }

    String surname() {
        return calledInFull ? name() : TelegramHtml.escape(lastName(player.fullName()));
    }

    /** Returns his team as people say it, such as "the Bucs", or "his team" without one. */
    String team() {
        return player.team() == null ? "his team"
                : "the " + ("TB".equals(player.team()) ? "Bucs"
                        : TeamNames.nickname(player.team()));
    }

    /** Returns what belongs to his team, such as "the Bengals'". */
    String teams() {
        return team() + (team().endsWith("s") ? "'" : "'s");
    }

    ContractOutlook inFull() {
        return new ContractOutlook(player, deal, news, seasonInjury, year, contractsFrom,
                true);
    }

    boolean sharesSurnameWith(ContractOutlook other) {
        return lastName(player.fullName()).equals(lastName(other.player().fullName()));
    }

    /** Returns the news of a new deal, unless the contract file already holds that deal. */
    Optional<Report> newDeal() {
        boolean held = deal.filter(latest -> latest.signed() >= year.season()
                && latest.through() >= year.next()).isPresent()
                && news.newDealAt().filter(contractsFrom::isBefore).isEmpty();
        return news.newDeal().filter(_ -> !held);
    }

    boolean signedNextSeason() {
        return deal.filter(held -> held.through() >= year.next()).isPresent();
    }

    /** Returns true when he can leave for any team before next season. */
    boolean freeAgentNext() {
        return deal.filter(held -> held.through() < year.next() && !held.teamCanKeepHim())
                .isPresent() && newDeal().isEmpty();
    }

    /** Returns true when he is signed for next season and nothing says he won't play it. */
    boolean settled() {
        return signedNextSeason() && !news.inDoubt();
    }

    /** Returns when he becomes a free agent, such as "in March". Call only with a deal. */
    String freeAgency() {
        return year.freeAgency(deal.orElseThrow().through());
    }

    /** Returns the last season he is signed for, such as "2031-2032". Call only with a deal. */
    String lastSeason() {
        int through = deal.orElseThrow().through();
        return "%d-%d".formatted(through, through + 1);
    }
}
