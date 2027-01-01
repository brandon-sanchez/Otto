package otto.dynasty;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;

import otto.format.TelegramHtml;
import otto.market.DraftPick;

import static otto.advice.CodeWritten.headline;
import static otto.advice.CodeWritten.paragraphs;

/** Writes what a rebuilding user does about a hurt player, as Telegram HTML. */
final class RebuildingWording {

    private static final List<String> ROUNDS = List.of("first", "second", "third", "fourth",
            "fifth", "sixth", "seventh");

    /** From this share of his value, two players are worth about the same. */
    private static final double ABOUT_THE_SAME = 0.95;

    private RebuildingWording() {
    }

    /**
     * A player of the user's to trade for the hurt one.
     *
     * @param share his trade value as a share of the hurt player's
     */
    record Offer(String name, double share) {
    }

    /** @param winningNow true when the player's manager is still playing to win this season */
    static DynastyNote buy(HurtPlayer hurt, String manager, boolean winningNow,
            Optional<Offer> offer, boolean tradesClosed) {
        String him = hurt.outlook().surname();
        String them = TelegramHtml.escape(manager);
        String give = offer.map(player -> ("I'd offer %s first. He's worth %s %s, but he can "
                        + "play for %s right away.").formatted(
                        TelegramHtml.escape(player.name()),
                        player.share() >= ABOUT_THE_SAME ? "about the same as"
                                : "a little less than", him, them))
                .orElse("I'd offer an older player who can play for %s right away."
                        .formatted(them));
        return new DynastyNote(
                paragraphs(headline("Yeah, I'd try to get " + hurt.outlook().name()),
                        (winningNow ? "%s, and %s needs players who can help right now. You're "
                                + "rebuilding, so you can wait for him to get healthy."
                                : "%s, so he can't help %s this season. You're rebuilding, so you "
                                + "can wait for him to get healthy.").formatted(
                                happened(hurt), them),
                        tradesClosed ? "Trades are closed in your league right now, so make an "
                                + "offer once they open again." : give),
                why(hurt));
    }

    static DynastyNote noDiscount(HurtPlayer hurt, String manager, boolean rebuilding,
            List<DraftPick> price, boolean tradesClosed) {
        String him = hurt.outlook().surname();
        String them = TelegramHtml.escape(manager);
        String patient = rebuilding
                ? "%s is rebuilding too and can wait for %s to get healthy just like you can."
                        .formatted(them, him)
                : ("Your league's season is over, so %s can wait for %s to get healthy just like "
                        + "you can.").formatted(them, him);
        String fair = price.isEmpty() ? ""
                : "If you still want him, a fair price is around %s.".formatted(picks(price));
        return new DynastyNote(
                paragraphs(headline("I wouldn't chase %s right now".formatted(
                                hurt.outlook().name())),
                        patient + " That means there's no reason to sell him cheap.",
                        tradesClosed ? "Trades are closed in your league right now anyway."
                                : fair),
                why(hurt));
    }

    static DynastyNote holding(HurtPlayer hurt, Optional<DraftPick> greatOffer,
            boolean tradesClosed) {
        if (!hurt.young()) {
            return new DynastyNote(
                    paragraphs(headline("Yeah, I'd try to trade " + hurt.outlook().name()),
                            "%s, and he's already %d. You're rebuilding, so he may be past his "
                                    .formatted(happened(hurt), hurt.age())
                                    + "best by the time you're ready to win.",
                            tradesClosed ? "Trades are closed in your league right now, so see "
                                    + "what you can get for him once they open again."
                                    : "So I'd see what you can get for him now."),
                    why(hurt));
        }
        String example = greatOffer.map(pick -> ", like " + pick(pick)).orElse("");
        return new DynastyNote(
                paragraphs(headline("No, I'd keep " + hurt.outlook().name()),
                        "You aren't trying to win right now, so you can wait for him. "
                                + back(hurt),
                        "I'd only trade him for a really great offer%s.".formatted(example)),
                why(hurt));
    }

    static DynastyNote tooOld(HurtPlayer hurt) {
        return new DynastyNote(
                paragraphs(headline("No, I'd leave %s alone".formatted(hurt.outlook().name())),
                        "%s, and he's already %d. You're rebuilding, so he may be past his best "
                                .formatted(happened(hurt), hurt.age())
                                + "by the time you're ready to win.",
                        "I'd go after someone younger instead."),
                why(hurt));
    }

    private static String happened(HurtPlayer hurt) {
        SeasonInjury injury = hurt.injury();
        if (injury.torn().isEmpty()) {
            return "He's out for the season";
        }
        boolean hisLastGame = injury.week().equals(OptionalInt.of(hurt.lastWeek()));
        return "He tore his " + injury.torn().get()
                + (hisLastGame ? " in Week " + hurt.lastWeek() : " this season");
    }

    private static String back(HurtPlayer hurt) {
        return hurt.readyForNextSeason()
                ? "He should have a chance to be ready for the start of next season."
                : "He might miss the start of next season, but that won't hurt you much.";
    }

    private static String why(HurtPlayer hurt) {
        ContractOutlook outlook = hurt.outlook();
        String age = "%s is %s%d".formatted(outlook.surname(), hurt.young() ? "only " : "",
                hurt.age());
        String deal = outlook.settled() ? ", and he's signed with %s through the %s season."
                .formatted(outlook.team(), outlook.lastSeason())
                : outlook.freeAgentNext() ? ". He's a free agent in March, so he could be on a new "
                        + "team next year." : ".";
        String history = !hurt.young()
                ? "Backs and receivers 26 or older who miss most of a year usually lose trade "
                        + "value and don't get it back by the next season."
                : hurt.back() ? "Young backs who miss most of a year usually hold their trade "
                        + "value. Older ones usually don't, so I wouldn't do this for a "
                        + "28-year-old."
                : "Young receivers who miss most of a year often lose some trade value, so "
                        + "I wouldn't pay full price for one.";
        return paragraphs(age + deal, history);
    }

    private static String picks(List<DraftPick> price) {
        DraftPick first = price.getFirst();
        if (price.size() == 1) {
            return pick(first);
        }
        DraftPick second = price.getLast();
        return pick(first) + " and " + (first.year() == second.year()
                ? pick(second, "") : pick(second));
    }

    private static String pick(DraftPick pick) {
        return pick(pick, pick.year() + " ");
    }

    private static String pick(DraftPick pick, String year) {
        String slot = pick.slot().map(place -> place.name().toLowerCase(Locale.ROOT) + " ")
                .orElse("");
        return (slot.startsWith("early") ? "an " : "a ") + slot + year + round(pick);
    }

    private static String round(DraftPick pick) {
        return ROUNDS.get(pick.round() - 1);
    }
}
