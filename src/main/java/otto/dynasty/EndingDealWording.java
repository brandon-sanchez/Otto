package otto.dynasty;

import java.util.Locale;
import java.util.Optional;

import otto.advice.Ordinal;
import otto.advice.Prose;
import otto.format.TelegramHtml;
import otto.matchup.Position;

import static otto.advice.CodeWritten.headline;
import static otto.advice.CodeWritten.paragraphs;

/** Writes what to do with a player whose deal is ending, as Telegram HTML. */
final class EndingDealWording {

    private EndingDealWording() {
    }

    static DynastyNote keep(ContractOutlook player, SeasonForm form,
            Optional<Quarterback> quarterback) {
        Optional<Report> tag = player.news().tag();
        String stays = tag.map(report -> ("He's a free agent in March, but %s might use the "
                        + "franchise tag to keep him, %s. If they do, I don't expect his usage to "
                        + "change much next season.").formatted(player.team(), report.credit()))
                .orElse("He's a free agent in March, but players as good as he is usually keep "
                        + "scoring after their deal runs out.");
        String healthy = player.news().healthy().map(report -> report.opening()
                + " he should be healthy for next season.").orElse("");
        String standing = "He's %s among %s in points per game in your league this season."
                .formatted(Ordinal.of(form.rank()), Position.valueOf(form.position()).plural());
        String history = "Since 2016, players in the top 12 at their position have done about as "
                + "well after their deal ran out as the ones who were still signed.";
        return new DynastyNote(
                paragraphs(headline("No, I'd keep " + player.name()), stays,
                        sellIf(quarterback)),
                paragraphs(season(player, form) + (healthy.isEmpty() ? " " + standing
                        : " " + healthy), tag.isPresent() ? "" : history));
    }

    private static String sellIf(Optional<Quarterback> quarterback) {
        if (quarterback.isEmpty()) {
            return "I'd only think about selling if he goes to a new team. We wouldn't know how "
                    + "he'd be used there.";
        }
        String name = TelegramHtml.escape(quarterback.get().name());
        return quarterback.get().retiring()
                .map(report -> ("%s might retire though, %s. I'd think about selling if that "
                        + "happens or if he goes to a new team, because we wouldn't know how he'd "
                        + "be used after that.").formatted(name, report.credit()))
                .orElse(("I'd only think about selling if he goes to a new team or %s retires. We "
                        + "wouldn't know how he'd be used after that.").formatted(name));
    }

    static DynastyNote shop(ContractOutlook player, SeasonForm form, boolean tradesClosed) {
        String risk = "RB".equals(form.position())
                ? "He might not be %s main back next year.".formatted(player.teams())
                : "He could be on a new team next year, with fewer passes coming his way.";
        return new DynastyNote(
                paragraphs(headline("Yeah, I'd try to trade " + player.name()),
                        "He's only signed through this season, making him a free agent in March. "
                                + risk,
                        tradesClosed ? "Trades are closed in your league right now, so see what "
                                + "you can get for him once they open again."
                                : "So I'd see what you can get for him before then."),
                paragraphs("Players like him usually drop off when their contract runs out. Since "
                                + "2016, about 6 in 10 of them scored a lot less the next year.",
                        "For players who were still signed, it was closer to 1 in 3."));
    }

    private static String season(ContractOutlook player, SeasonForm form) {
        String work = "RB".equals(form.position())
                ? "%.0f rushing yards and %.0f catches".formatted(form.rushingYards(),
                        form.catches())
                : "%.0f catches for %.0f yards".formatted(form.catches(), form.receivingYards());
        String ended = player.seasonOver() ? " before " + injury(player.player().injury())
                + " ended his season" : "";
        return "He %s %s in %s games%s.".formatted(player.seasonOver() ? "had" : "has", work,
                Prose.count(form.games()), TelegramHtml.escape(ended));
    }

    /** Names an injury from Sleeper's listing of it, such as "Knee - ACL" or "Undisclosed". */
    private static String injury(Optional<String> listed) {
        String part = listed.map(text -> text.split(" - ")[0].toLowerCase(Locale.ROOT))
                .filter(text -> !text.equals("undisclosed")).orElse("");
        return part.isBlank() ? "an injury"
                : ("aeiou".indexOf(part.charAt(0)) >= 0 ? "an " : "a ") + part + " injury";
    }
}
