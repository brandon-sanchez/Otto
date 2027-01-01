package otto.draft;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import otto.advice.BundlePlayer;
import otto.advice.Prose;
import otto.format.TelegramHtml;

/** The words every draft answer shares, with names escaped for Telegram. */
final class Wording {

    private static final Map<String, String> POSITIONS = Map.of("QB", "quarterback", "RB",
            "running back", "WR", "receiver", "TE", "tight end");

    private Wording() {
    }

    /** Puts a blank line between the paragraphs that have something to say. */
    static String paragraphs(String... paragraphs) {
        return Stream.of(paragraphs).filter(paragraph -> !paragraph.isBlank())
                .collect(Collectors.joining("\n\n"));
    }

    /** Writes a headline, whose full stop a name such as "Omar Cooper Jr." already brings. */
    static String headline(String text) {
        return "<b>" + text + (text.endsWith(".") ? "" : ".") + "</b>";
    }

    static String position(String position) {
        return POSITIONS.get(position);
    }

    /** Returns the position the way people shorten it, such as "back". */
    static String brief(String position) {
        return "RB".equals(position) ? "back" : position(position);
    }

    static String name(Prospect player) {
        return TelegramHtml.escape(player.name());
    }

    static String surname(Prospect player) {
        return TelegramHtml.escape(lastName(player.name()));
    }

    private static String lastName(String fullName) {
        String surname = BundlePlayer.surname(fullName);
        boolean saintName = fullName.contains(" St. " + surname);
        return saintName ? "St. " + surname : surname;
    }

    /** Returns how much more the first player costs, such as "about 40% more than". */
    static String moreThan(int value, int other) {
        double times = (double) value / Math.max(1, other);
        return times >= 2 ? "more than twice as much as"
                : "about %d%% more than".formatted(5 * Math.round((times - 1) * 20));
    }

    /** Returns what the user's own players say about a position, to follow a full stop. */
    static String shortReason(Need need) {
        return switch (need.reason()) {
            case Need.Reason.Aging(List<Need.Held> best) -> "%s won't be around much longer."
                    .formatted(listed(best, held -> lastName(held.name())));
            case Need.Reason.Thin(List<Need.Held> best, int _) when best.isEmpty() ->
                    "You don't have a %s yet.".formatted(brief(need.position()));
            case Need.Reason.Thin(List<Need.Held> _, int worse) when worse == 0 ->
                    "No team in your league is weaker there.";
            case Need.Reason.Thin(List<Need.Held> _, int worse) ->
                    "Only %s in your league %s weaker there.".formatted(teams(worse),
                            worse == 1 ? "is" : "are");
            case Need.Reason.Unfilled(List<String> have, int _) when have.isEmpty() ->
                    "You don't have a %s yet.".formatted(brief(need.position()));
            case Need.Reason.Unfilled(List<String> _, int open) ->
                    "You still have %s to fill there.".formatted(spots(open));
            case Need.Reason.Wanted() -> "";
        };
    }

    /** Returns the same reason with the players behind it, or blank when nothing calls for one. */
    static String fullReason(Need need) {
        return switch (need.reason()) {
            case Need.Reason.Aging(List<Need.Held> best) ->
                    "%s, and %s, so you do need one soon.".formatted(yourBest(need, best),
                            ages(best));
            case Need.Reason.Thin(List<Need.Held> best, int _) when best.isEmpty() ->
                    "You don't have a %s yet, so you do need one.".formatted(
                            brief(need.position()));
            case Need.Reason.Thin(List<Need.Held> best, int worse) ->
                    "%s, and %s would get less for theirs in a trade, so you do need one."
                            .formatted(yourBest(need, best), worse == 0
                                    ? "no team in your league" : "only " + teams(worse));
            case Need.Reason.Unfilled(List<String> have, int open) when have.isEmpty() ->
                    "You have %s that a %s can fill.".formatted(spots(open),
                            brief(need.position()));
            case Need.Reason.Unfilled(List<String> have, int _) -> "You only have %s at %s so far."
                    .formatted(Prose.listed(have.stream().map(TelegramHtml::escape).toList()),
                            position(need.position()));
            case Need.Reason.Wanted() -> "";
        };
    }

    private static String spots(int open) {
        return open == 1 ? "a starting spot" : open + " starting spots";
    }

    private static String yourBest(Need need, List<Need.Held> best) {
        return "Your best %s %s".formatted(brief(need.position()) + (best.size() == 1 ? " is"
                : "s are"), listed(best, Need.Held::name));
    }

    private static String ages(List<Need.Held> best) {
        List<Integer> ages = best.stream().map(held -> held.age().orElseThrow()).toList();
        if (best.size() == 1) {
            return "he's " + ages.getFirst();
        }
        return ages.stream().distinct().count() > 1
                ? "they're " + Prose.listed(ages.stream().map(String::valueOf).toList())
                : "they're %s %d".formatted(best.size() == 2 ? "both" : "all", ages.getFirst());
    }

    private static String teams(int count) {
        return count + (count == 1 ? " team" : " teams");
    }

    private static String listed(List<Need.Held> players, Function<Need.Held, String> name) {
        return Prose.listed(players.stream().map(name).map(TelegramHtml::escape).toList());
    }

    /** Returns how often players like him worked out, such as "9 of the 11 backs drafted in...". */
    static String trackRecord(HitRate rate) {
        return "From 2017 to 2023, %d of the %d %ss drafted in %s became fantasy starters within "
                .formatted(rate.hits(), rate.drafted(), brief(rate.position()), rate.rounds())
                + "three years.";
    }
}
