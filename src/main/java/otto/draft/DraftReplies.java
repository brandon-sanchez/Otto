package otto.draft;

import java.util.List;
import java.util.Set;

import otto.advice.CodeWritten;
import otto.advice.Prose;
import otto.lineup.PlayerPositions;
import otto.trade.LeaguePicks;

import static otto.advice.CodeWritten.paragraphs;
import static otto.draft.Wording.position;

/** The draft answers that name no player to take. */
final class DraftReplies {

    private DraftReplies() {
    }

    static DraftNote draftOutOfReach() {
        return new DraftNote("""
                <b>I can't see your draft right now.</b>

                Sleeper isn't answering, so I don't know who's already been picked.

                Ask me again in a few minutes.""",
                "I check who's gone right before I answer, so I never tell you to take someone "
                        + "who's already been picked.");
    }

    static DraftNote noValues() {
        return new DraftNote("""
                <b>I can't say who to take right now.</b>

                I go by what players are worth in trades, and I couldn't get that today.

                Ask me again tomorrow.""",
                "I check trade values once a day, and I don't have an older list to go by.");
    }

    static DraftNote auction() {
        return new DraftNote("""
                <b>There's no pick to plan in an auction.</b>

                You can bid on anyone, so it comes down to price and not where you draft.

                Ask me what a player is worth before you bid on him.""",
                "My draft advice is about who will still be there at your pick, and everyone is "
                        + "there in an auction.");
    }

    /**
     * Says the class has no prices yet.
     *
     * @param beforeFebruary true while the class isn't due on the lists yet
     */
    static DraftNote tooEarly(int year, List<Need> needs, LeaguePicks.Held held,
            boolean beforeFebruary) {
        String first = needs.stream().findFirst()
                .map(need -> "Look at %ss first. %s".formatted(position(need.position()),
                        Wording.shortReason(need)).strip())
                .orElse("You don't have a position you have to fill, so plan on taking the best "
                        + "player you can get.");
        String picks = held.picks().isEmpty() ? "You don't have a pick in that draft right now."
                : "You have %s in that draft.".formatted(Prose.listed(held.picks().stream()
                        .map(PickFinder::words)
                        .map(pick -> (pick.startsWith("early") ? "an " : "a ") + pick)
                        .toList()));
        return new DraftNote(paragraphs("<b>It's too early to name anyone.</b>",
                "The %d rookies don't have trade values yet. %s".formatted(year, first),
                beforeFebruary ? "Ask me again in February." : "Ask me again in a few weeks."),
                paragraphs("Last year's class got trade values in February, before the NFL draft.",
                        picks + (held.tradesKnown() ? ""
                                : " I couldn't see which picks have been traded, so that's a "
                                        + "guess.")));
    }

    static DraftNote noDraft() {
        return new DraftNote("""
                <b>Your league doesn't have a draft coming up yet.</b>

                It shows up once your commissioner sets one up on Sleeper.

                Ask me again then.""",
                "I go by your league's own draft, so I need its rounds and order first.");
    }

    /** @param someIn true when at least one team has its keepers in */
    static String keepersToCome(boolean someIn) {
        return (someIn ? "Some teams don't have keepers in yet" : "Keepers aren't in yet")
                + ", so some players may be kept.";
    }

    /**
     * Says the last picks have to go to a kicker or a defense.
     *
     * @param open the kicker and defense spots he has to fill
     * @param left how many picks he has left, this one included
     */
    static DraftNote kickerOrDefense(Set<String> open, int left) {
        String who = open.size() > 1 ? "a kicker or a defense"
                : open.contains(PlayerPositions.KICKER) ? "a kicker" : "a defense";
        return new DraftNote(paragraphs("<b>Take %s.</b>".formatted(who),
                left == 1 ? "It's your last pick and you still need one."
                        : "You have %d picks left and you still need both.".formatted(left)),
                "Your league starts them, and a spot you leave empty scores nothing.");
    }

    /**
     * Says a pick has to fill a starting spot.
     *
     * @param at where he picks, as the headline names it
     * @param left how many picks he has left, this one included
     * @param open how many starting spots he has to fill
     */
    static DraftNote lastSpot(Prospect player, Need need, String at, int left, int open) {
        String position = position(need.position());
        return new DraftNote(paragraphs(CodeWritten.headline("Take " + Wording.name(player) + at),
                (left == 1 ? "It's your last pick and you still need a %s.".formatted(position)
                        : "You have %d picks left and %d starting spots to fill, so it's time to "
                                .formatted(left, open) + "get a %s.".formatted(position))
                        + " He's the best one left."),
                Wording.fullReason(need));
    }

    static DraftNote anotherYear(int asked, int draftYear) {
        return asked > draftYear ? new DraftNote("""
                <b>It's too early to name anyone for %d.</b>

                That draft is too far away to know who you could take.

                If you meant your %d draft, tell me which pick, like 1.05."""
                        .formatted(asked, draftYear),
                "I go by what people pay for players in trades today, and that can change a lot "
                        + "in a year.")
                : new DraftNote("""
                <b>I can only help with your %1$d draft.</b>

                That's the next one I can see for your league, so I can't say who to take with a \
                %2$d pick.

                Tell me which pick you mean in %1$d, like 1.05.""".formatted(draftYear, asked),
                        "I look up your league's next draft on Sleeper each time you ask.");
    }

    static DraftNote noSuchPick(String asked, PickGrid grid) {
        return new DraftNote(paragraphs("<b>There's no %s in this draft.</b>".formatted(asked),
                "It has %d teams%s.".formatted(grid.teams(), grid.rounds() == 0 ? ""
                        : " and %d %s".formatted(grid.rounds(),
                                grid.rounds() == 1 ? "round" : "rounds")),
                "Tell me which pick you mean, like 1.05."),
                "That comes from your league's draft settings on Sleeper.");
    }

    static DraftNote pickGone(String pick) {
        return new DraftNote(paragraphs("<b>%s has already been made.</b>".formatted(pick),
                "Tell me which pick is next for you and I'll say who to take."),
                "I checked your draft on Sleeper just now.");
    }

    /** @param drafted true when he has already made picks in this draft */
    static DraftNote noPicks(boolean drafted) {
        return new DraftNote(paragraphs("<b>You don't have a pick %s this draft.</b>".formatted(
                drafted ? "left in" : "in"),
                "You'd have to trade for one. Tell me which pick you're after and I'll say who "
                        + "you could get there."),
                "That's from your league's picks on Sleeper, trades included.");
    }

    /**
     * Says where a pick is assumed to fall before the draft has an order.
     *
     * @param placed true when it is known to be early, in the middle or late
     */
    static String guessedPlace(String pick, boolean placed, boolean tradesKnown) {
        return "Your league hasn't set the draft order yet, so I'm guessing %s%s.%s".formatted(
                placed ? "" : "you pick in the middle, ", "around " + pick, tradesKnown ? ""
                        : " I also couldn't see which picks have been traded.");
    }

    static String notYours(String pick) {
        return "You don't have a pick there right now, so I went with %s.".formatted(pick);
    }
}
