package otto.dynasty;

import java.util.Optional;

import org.springframework.stereotype.Component;

import otto.advice.Prose;
import otto.directory.DirectoryPlayer;
import otto.directory.PlayerLookup;
import otto.nflverse.Contracts;
import otto.sleeper.SourceResult;

import static otto.advice.CodeWritten.headline;
import static otto.advice.CodeWritten.paragraphs;

/** Tells the user how long a player is signed for. */
@Component
public class ContractLength {

    private static final int WORTH_SAYING_MILLIONS = 1;

    private final PlayerLookup lookup;
    private final ContractOutlooks outlooks;

    ContractLength(PlayerLookup lookup, ContractOutlooks outlooks) {
        this.lookup = lookup;
        this.outlooks = outlooks;
    }

    /**
     * Returns how long a player is signed for and what he signed.
     *
     * <p>Side effects: one Sleeper news request, and a research cache write
     * when the feed held something new.
     *
     * @param reference the player, by name or Sleeper id
     * @return the answer as Telegram HTML, or why there is none
     */
    public SourceResult<String> of(String reference) {
        return switch (lookup.find(reference)) {
            case PlayerLookup.Match.NotFound notFound ->
                    new SourceResult.Unavailable<>("player", notFound.reason());
            case PlayerLookup.Match.Found(DirectoryPlayer player) -> outlooks.read(player)
                    .<SourceResult<String>>map(outlook -> new SourceResult.Ok<>(answer(outlook)))
                    .orElseGet(() -> new SourceResult.Unavailable<>("contracts",
                            "I can't look up %s's contract right now".formatted(
                                    player.fullName())));
        };
    }

    private static String answer(ContractOutlook player) {
        Optional<Contracts.Deal> deal = player.deal();
        if (player.newDeal().isPresent()) {
            return paragraphs("<b>%s just got a new deal.</b>".formatted(player.name()),
                    "I saw the news, but I don't have the length yet. Ask me again in a few days.");
        }
        if (deal.isEmpty()) {
            return paragraphs("<b>I don't have a contract for %s.</b>".formatted(player.name()),
                    "He's probably a free agent, or he signed too recently for me to have it.");
        }
        Contracts.Deal held = deal.get();
        String signed = "%s is signed through the %s season".formatted(player.name(),
                player.lastSeason());
        if (held.teamCanKeepHim()) {
            return paragraphs(headline(signed), ("%s can still keep him after that if they want "
                    + "to, because he won't have played long enough to leave on his own.")
                    .formatted(ContractWording.capitalized(player.team())), terms(player, held));
        }
        return paragraphs(headline(signed + ", making him a free agent "
                + player.freeAgency()), terms(player, held), ContractWording.tag(player));
    }

    private static String terms(ContractOutlook player, Contracts.Deal deal) {
        String length = deal.years() == 1 ? "one-year" : Prose.count(deal.years()) + "-year";
        if (deal.rookie()) {
            return "He's still on his rookie deal"
                    + (deal.through() > deal.signed() + deal.years() - 1
                            ? ", and his team added an extra year to it." : ".");
        }
        String with = deal.traded() || player.player().team() == null ? ""
                : " with " + player.team();
        String when = deal.signed() == player.year().today().getYear() ? "this year"
                : "in " + deal.signed();
        String guaranteed = deal.guaranteedMillions() == null
                || deal.guaranteedMillions() < WORTH_SAYING_MILLIONS ? ""
                : ", with $%d million guaranteed".formatted(Math.round(deal.guaranteedMillions()));
        return "He signed %s %s %s%s %s%s.".formatted(
                length.startsWith("eight") ? "an" : "a", length,
                deal.extension() ? "extension" : "deal", with, when, guaranteed);
    }
}
