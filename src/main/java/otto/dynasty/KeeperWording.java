package otto.dynasty;

import java.util.Optional;

import otto.dynasty.KeeperChoice.Option;

import static otto.advice.CodeWritten.headline;
import static otto.advice.CodeWritten.paragraphs;

/** Writes which of two players to keep, as Telegram HTML. */
final class KeeperWording {

    private static final double BIG_DROP = 0.25;

    private KeeperWording() {
    }

    static DynastyNote answer(KeeperCall call) {
        ContractOutlook keep = call.keep().outlook();
        ContractOutlook drop = call.drop().outlook();
        String take = headline("Keep " + keep.name());
        return switch (call.reason()) {
            case NEITHER_ALLOWED -> new DynastyNote(paragraphs(
                    "<b>You can't keep either one.</b>",
                    "%s and %s have both been kept as many times as your league allows."
                            .formatted(keep.surname(), drop.surname())), contracts(call));
            case ONLY_ONE_ALLOWED -> new DynastyNote(paragraphs(take,
                    "%s has been kept as many times as your league allows, so you can't keep him "
                            .formatted(drop.surname()) + "again."), contracts(call));
            case NEWS -> new DynastyNote(
                    paragraphs(take, inDoubt(drop), stillSafer(keep)),
                    paragraphs(newsBehind(call.drop())));
            case CONTRACT -> new DynastyNote(
                    paragraphs(take, saferDeal(keep, drop)),
                    "Since 2016, about 6 in 10 starters whose deal ran out scored a lot less the "
                            + "next year. For players who were still signed, it was closer to 1 "
                            + "in 3.");
            case VALUE -> new DynastyNote(paragraphs(take, worthMore(call),
                    worthKnowing(keep)), contracts(call));
            case COST -> new DynastyNote(paragraphs(take,
                    (call.worthTheSame() ? "They're worth about the same in trades, but %s costs "
                            + "you more to keep." : "%s is worth more in trades, but he also "
                            + "costs you more to keep.").formatted(drop.surname()),
                    worthKnowing(keep)), contracts(call));
            case EITHER -> new DynastyNote(paragraphs("<b>You can't go wrong with either one.</b>",
                    "%s and %s are worth about the same for next season, so go with whoever you "
                            .formatted(keep.surname(), drop.surname()) + "like more."),
                    contracts(call));
        };
    }

    static String saferDeal(ContractOutlook signed, ContractOutlook leaving) {
        return paragraphs("They're worth about the same, but %s is signed with %s through the %s "
                        .formatted(signed.surname(), signed.team(), signed.lastSeason())
                        + "season.",
                "%s is a free agent in March, and he could end up anywhere.".formatted(
                        leaving.surname()));
    }

    static String inDoubt(ContractOutlook player) {
        return signed(player) + doubt(player);
    }

    static String worthMore(KeeperCall call) {
        double times = (double) call.keep().value() / Math.max(1, call.drop().value());
        return "He's worth %s %s.".formatted(times >= 2 ? "more than twice as much in trades as"
                        : "about %d%% more in trades than".formatted(
                                5 * Math.round((times - 1) * 20)),
                call.drop().outlook().surname());
    }

    private static String signed(ContractOutlook player) {
        return player.signedNextSeason()
                ? "%s is signed with %s through the %s season, but he".formatted(
                        player.surname(), player.team(), player.lastSeason())
                : player.surname();
    }

    private static String doubt(ContractOutlook player) {
        if (player.news().notBack().isPresent()) {
            return (player.signedNextSeason() ? "'s" : " has")
                    + " been away from the team for personal reasons. It isn't clear if he'll "
                    + "play for them next year.";
        }
        return " might retire, %s.".formatted(player.news().retiring().orElseThrow().credit());
    }

    private static String stillSafer(ContractOutlook player) {
        return player.freeAgentNext()
                ? "%s is a free agent in March, but he's still the safer one to keep.".formatted(
                        player.surname())
                : "%s is the safer one to keep.".formatted(player.surname());
    }

    private static String newsBehind(Option drop) {
        String reported = drop.outlook().news().notBack().map(report ->
                "%s %s isn't expected to play again this season.".formatted(report.opening(),
                        drop.outlook().surname())).orElse("");
        String fell = drop.monthTrend().filter(change -> change <= -BIG_DROP)
                .map(change -> "His trade value has %sdropped by %s in the last month.".formatted(
                        reported.isEmpty() ? "" : "also ", share(-change))).orElse("");
        String both = (reported + " " + fell).strip();
        return both.isEmpty() ? "Nobody knows yet if %s plays next year, and you'd lose the spot "
                .formatted(drop.outlook().surname()) + "if he doesn't." : both;
    }

    private static String share(double drop) {
        return drop >= 0.53 ? "more than half" : drop > 0.47 ? "about half"
                : drop >= 0.43 ? "almost half" : "about %.0f%%".formatted(100 * drop);
    }

    private static String worthKnowing(ContractOutlook keep) {
        return ContractWording.tag(keep).isEmpty() && keep.freeAgentNext()
                ? "He's a free agent in March though, so he could be on a new team next year."
                : ContractWording.tag(keep);
    }

    private static String contracts(KeeperCall call) {
        return paragraphs(contract(call.keep().outlook()), contract(call.drop().outlook()));
    }

    private static String contract(ContractOutlook player) {
        Optional<String> length = player.deal().filter(_ -> player.newDeal().isEmpty())
                .map(_ -> "%s is signed through the %s season.".formatted(player.surname(),
                        player.lastSeason()));
        return length.orElse("I don't have %s's contract yet.".formatted(player.surname()));
    }
}
