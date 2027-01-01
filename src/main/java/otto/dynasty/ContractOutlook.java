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
 * @param deal empty when the contract file lists none, as for a free agent
 * @param contractsFrom when the contract file was last updated
 */
record ContractOutlook(DirectoryPlayer player, Optional<Contracts.Deal> deal, PlayerNews news,
        NflYear year, Instant contractsFrom) {

    String name() {
        return TelegramHtml.escape(player.fullName());
    }

    String surname() {
        return TelegramHtml.escape(lastName(player.fullName()));
    }

    /** Returns his team as people say it, such as "the Bucs", or "his team" without one. */
    String team() {
        return player.team() == null ? "his team"
                : "the " + ("TB".equals(player.team()) ? "Bucs"
                        : TeamNames.nickname(player.team()));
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
