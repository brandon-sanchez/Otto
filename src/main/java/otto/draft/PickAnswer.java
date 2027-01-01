package otto.draft;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.stream.Stream;

import otto.advice.CodeWritten;
import otto.advice.Prose;

import static otto.draft.Wording.brief;
import static otto.draft.Wording.name;
import static otto.advice.CodeWritten.paragraphs;
import static otto.draft.Wording.position;
import static otto.draft.Wording.surname;

/**
 * Writes what to do with one pick, and why.
 *
 * @param nextPick the user's next pick after this one, empty when he has
 *        none or it isn't known
 * @param noNeed why need doesn't come into it, for when there is none
 */
record PickAnswer(PickQuestion question, Spot spot, PickGrid grid, PlayerPool pool,
        List<Need> needs, OptionalInt nextPick, String noNeed) {

    private static final int OLD_VALUES_DAYS = 7;

    private static final int PICKS_THAT_COUNT_AS_EARLY = 2;

    private static final double WORTH_A_LOT_MORE_RATIO = 1.25;

    /**
     * The pick being planned.
     *
     * @param named how the headline names it, such as " at 1.05"; blank when
     *        the user wrote it that way himself
     * @param guess what has to be said when the pick's place is a guess,
     *        blank when it is known
     */
    record Spot(int pick, String named, String guess) {
    }

    DraftNote write() {
        return switch (PickCall.decide(pool, grid.openBefore(spot.pick()), needs)) {
            case PickCall.Take take -> new DraftNote(taken(take), whyTaken(take));
            case PickCall.PassOnNeed pass -> new DraftNote(
                    pass.bestOfAll() ? star(pass) : reach(pass),
                    pass.bestOfAll() ? whyStar(pass) : whyReach(pass));
            case PickCall.LongShot shot -> new DraftNote(longShot(), whyLongShot(shot));
            case PickCall.NobodyListed _ -> new DraftNote(paragraphs(
                    CodeWritten.headline("Take whoever you like most" + spot.named()),
                    "Everyone people trade for should be gone by %s, so I don't have a favorite "
                            .formatted(grid.label(spot.pick())) + "there.", spot.guess()),
                    "I go by what people pay in trades, and nobody that far down has a price.");
        };
    }

    private String taken(PickCall.Take take) {
        String best = "He's the best player " + (take.bestOfAll() ? inThePool() : "left");
        String even = Prose.listed(take.even().stream().map(Wording::name).toList());
        String reason = take.need().map(need -> {
            if (take.even().isEmpty()) {
                return "%s and you %s a %s. %s".formatted(take.best() ? best
                        : "Nobody left is worth much more than him,", need.onlyWanted() ? "want"
                        : "need", position(need.position()), Wording.shortReason(need));
            }
            List<String> all = new ArrayList<>(List.of("He"));
            take.even().stream().map(Wording::name).forEach(all::add);
            return "%s are %sworth about the same, so %s. %s".formatted(Prose.listed(all),
                    take.even().size() == 1 ? "" : "all ",
                    need.onlyWanted() ? "go with the one you want" : "I'd go with the one you need",
                    Wording.shortReason(need));
        }).orElseGet(() -> take.even().isEmpty()
                ? "%s, and %s.".formatted(best, noNeed)
                : "%s, but %s %s worth about the same. %s, so go with whoever you like most."
                        .formatted(best, even, take.even().size() == 1 ? "is" : "are",
                                Character.toUpperCase(noNeed.charAt(0)) + noNeed.substring(1)));
        return paragraphs(take(name(take.player()), spot.named()), reason.strip(), spot.guess());
    }

    private String whyTaken(PickCall.Take take) {
        Prospect player = take.player();
        String price = take.even().isEmpty()
                ? take.runnerUp().map(next -> price(player, next, "the next best player "
                        + "left")).orElse("")
                : "Less than %d%% separates %s in trades right now.".formatted(spread(take),
                        Prose.listed(Stream.concat(Stream.of(player), take.even().stream())
                                .map(Wording::surname).toList()));
        return paragraphs(take.need().map(Wording::fullReason).orElse(""), price,
                rate(player).map(rate -> Wording.trackRecord(rate) + (rate.smallGroup()
                        ? " That's a small group, so treat it as a lean."
                        : rate.uncommon() ? " So he's still a risk." : ""))
                        .orElse(""),
                caveats());
    }

    private static String price(Prospect player, Prospect next, String who) {
        return player.value() <= next.value() * PickCall.ABOUT_EQUAL_MAX_RATIO
                ? "%s and %s, %s, are worth about the same in trades right now.".formatted(
                        surname(player), surname(next), who)
                : "%s is worth %s %s, %s, in trades right now.".formatted(surname(player),
                        Wording.moreThan(player.value(), next.value()), surname(next), who);
    }

    private static int spread(PickCall.Take take) {
        List<Integer> values = new ArrayList<>(List.of(take.player().value()));
        take.even().forEach(player -> values.add(player.value()));
        double most = values.stream().mapToInt(Integer::intValue).max().orElseThrow();
        double least = values.stream().mapToInt(Integer::intValue).min().orElseThrow();
        return 5 * (int) Math.floor((most / least - 1) * 20 + 1);
    }

    private String star(PickCall.PassOnNeed pass) {
        String need = position(pass.need().position());
        String stands = pass.need().onlyWanted()
                ? "He's the best player %s, and I wouldn't pass on him for a %s.".formatted(
                        inThePool(), need)
                : "I know you need a %s, but he's the best player %s and I wouldn't pass on him "
                        .formatted(need, inThePool()) + "for that.";
        return paragraphs(headline(pass), stands, sellThePick(pass.need()), spot.guess());
    }

    private String whyStar(PickCall.PassOnNeed pass) {
        String need = brief(pass.need().position());
        String reason = Wording.fullReason(pass.need());
        String gap = pass.wanted().map(wanted -> "%s is worth %s more than any %s you could take "
                .formatted(surname(pass.player()), pass.player().value()
                        >= wanted.value() * WORTH_A_LOT_MORE_RATIO ? "a lot" : "a bit",
                                need) + "here.")
                .orElse("%s is the best player left, and there's no %s left worth taking."
                        .formatted(surname(pass.player()), need));
        return paragraphs(reason, (reason.isBlank() ? "" : "But ") + gap + " It's easier to trade "
                + "for a %s later than to trade for a player like him.".formatted(need),
                caveats());
    }

    private String reach(PickCall.PassOnNeed pass) {
        String need = position(pass.need().position());
        if (pass.wanted().isEmpty()) {
            return paragraphs(headline(pass), "He's the best player left, and there's no %s left "
                    .formatted(need) + "worth taking here.", spot.guess());
        }
        Prospect wanted = pass.wanted().get();
        int usual = grid.pickOf(wanted.turn());
        if (usual - spot.pick() < PICKS_THAT_COUNT_AS_EARLY) {
            return paragraphs(headline(pass), "The best %s left is %s, but he's worth %s than %s "
                    .formatted(brief(pass.need().position()), name(wanted), pass.player().value()
                            >= wanted.value() * WORTH_A_LOT_MORE_RATIO ? "a lot less" : "less",
                            surname(pass.player())) + "in trades.",
                    sellThePick(pass.need()), spot.guess());
        }
        String early = question.position().isPresent()
                ? "The best %s left is %s, but %s is too early for him. ".formatted(
                        brief(pass.need().position()), name(wanted), grid.label(spot.pick()))
                : "You do need a %s, but %s is too early for %s, the best one left. ".formatted(
                        need, grid.label(spot.pick()), name(wanted));
        if (!grid.holds(usual)) {
            return paragraphs(headline(pass), early + "He often isn't drafted at all." + guessed(),
                    "Try to pick him up after the draft.", spot.guess());
        }
        if (nextPick.isPresent() && usual >= nextPick.getAsInt()) {
            return paragraphs(headline(pass), early + "He usually goes around %s.".formatted(
                    grid.label(usual)) + guessed(), "You pick again at %s, so look for him there."
                            .formatted(grid.label(nextPick.getAsInt())), spot.guess());
        }
        return paragraphs(headline(pass), early + "He should still be there around %s.".formatted(
                grid.label(usual)) + guessed(), "If you want %s, try trading back %s.".formatted(
                        surname(wanted), distance(usual)), spot.guess());
    }

    private String whyReach(PickCall.PassOnNeed pass) {
        String price = pass.wanted().map(wanted -> "%s is worth %s %s in trades right now."
                .formatted(surname(pass.player()), Wording.moreThan(pass.player().value(),
                        wanted.value()), surname(wanted))).orElse("");
        String rate = pass.wanted().flatMap(wanted -> rate(wanted).map(his -> his.share() >= 0.5
                ? "I do like %s for your team. %s I just wouldn't take him that early.".formatted(
                        surname(wanted), Wording.trackRecord(his))
                : "%s is a risk too. %s".formatted(surname(wanted), Wording.trackRecord(his))))
                .orElse("");
        return paragraphs(price, rate.isBlank() ? Wording.fullReason(pass.need()) : rate,
                caveats());
    }

    private String longShot() {
        Optional<String> asked = question.position().filter(each -> !"RB".equals(each));
        String other = asked.orElse("WR");
        HitRate others = HitRate.late(other);
        return paragraphs(take("a running back", (question.position().isEmpty() ? spot.named()
                        : asked.isEmpty() ? "" : " instead") + ", or trade the pick"),
                "It's a long shot either way. Backs the NFL drafts in round 4 or later turn into "
                        + "starters %s, and %ss %s.".formatted(HitRate.late("RB").howOften(),
                                position(other), others.rare() ? "almost never do"
                                        : others.howOften()), spot.guess());
    }

    private String whyLongShot(PickCall.LongShot shot) {
        String other = question.position().filter(asked -> !"RB".equals(asked)).orElse("WR");
        HitRate others = HitRate.late(other);
        return paragraphs("%s For %ss it was %d of %d.".formatted(
                Wording.trackRecord(HitRate.late("RB")), position(other), others.hits(),
                others.drafted()),
                "If you keep the pick, %s is the best back who should still be there.".formatted(
                        name(shot.back())), caveats());
    }

    private String caveats() {
        return paragraphs(pool.rookies() && !pool.nflDraftHeld()
                ? "The NFL draft hasn't happened yet, so these values can still move a lot." : "",
                pool.ageDays() > OLD_VALUES_DAYS ? "The trade values I have are %d days old."
                        .formatted(pool.ageDays()) : "");
    }

    private Optional<HitRate> rate(Prospect player) {
        return pool.nflDraftHeld()
                ? player.nflRound().map(round -> HitRate.of(player.position(), round))
                : Optional.empty();
    }

    private String guessed() {
        return pool.turnsKnown() ? "" : " That's my guess from trade values, because I can't see "
                + "where people are drafting him right now.";
    }

    private String distance(int usual) {
        int picks = usual - spot.pick();
        if (picks <= 2) {
            return "a spot or two";
        }
        return picks <= 5 ? "a few spots" : "to around " + grid.label(usual);
    }

    private static String sellThePick(Need need) {
        return "If you really want a %s, see what someone would give you for the pick first."
                .formatted(brief(need.position()));
    }

    private String inThePool() {
        return pool.rookies() ? "in this class" : "in this draft";
    }

    private String headline(PickCall.PassOnNeed pass) {
        return question.position().isPresent()
                ? CodeWritten.headline("%s take %s instead".formatted(
                        question.tradedBack() ? "Then I'd" : "I'd", name(pass.player())))
                : take(name(pass.player()), spot.named());
    }

    private String take(String whom, String where) {
        return CodeWritten.headline(
                (question.tradedBack() ? "Then take " : "Take ") + whom + where);
    }
}
