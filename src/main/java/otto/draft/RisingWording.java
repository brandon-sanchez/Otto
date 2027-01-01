package otto.draft;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import otto.format.TelegramHtml;
import otto.matchup.TeamNames;

import static otto.draft.Wording.brief;
import static otto.advice.CodeWritten.headline;
import static otto.advice.CodeWritten.paragraphs;
import static otto.draft.Wording.position;

/** The answers about rookies who are getting the ball more. */
final class RisingWording {

    private RisingWording() {
    }

    /** How the user could get a player right now. */
    enum Way {
        /** Another team has him, and trades are open. */
        TRADE,
        /** Another team has him, and trades are closed until next season. */
        WAIT,
        /** Nobody in the league has him. */
        PICK_UP,
        /** Another team has him in a redraft league, and trades are closed. */
        OUT_OF_REACH,
        /** The redraft league he would help in has finished its season. */
        SEASON_OVER;

        boolean onlyInNextDraft() {
            return this == OUT_OF_REACH || this == SEASON_OVER;
        }
    }

    static DraftNote get(RisingRookies.Riser riser, Way way, boolean longTerm) {
        String name = TelegramHtml.escape(riser.player().fullName());
        String position = riser.player().position();
        RoleGrowth growth = riser.growth();
        String more = "%s been %s %s since week %d".formatted(team(growth.team()),
                "RB".equals(position) ? "giving him the ball" : "throwing to him",
                growth.howMuchMore(), growth.since());
        String because = more + ", and you could use another %s.".formatted(position(position));
        String remember = headline("Remember %s for next season's draft".formatted(name));
        String message = switch (way) {
            case TRADE -> paragraphs(headline("See if you can get " + name),
                    because + " I'd ask now before his price goes up.");
            case WAIT -> paragraphs(headline("Keep an eye on " + name), because,
                    "Trades are closed in your league right now, so ask about him once they open "
                            + "again.");
            case PICK_UP -> paragraphs(headline("Pick up " + name), because,
                    "Nobody in your league has him, so I'd move before someone else does.");
            case OUT_OF_REACH -> paragraphs(remember, more + ".", "Another team has him and "
                    + "trades are closed in your league, so you can't get him right now.");
            case SEASON_OVER -> paragraphs(remember, more + ".", "Your league's season is over, "
                    + "so there's no reason to get him right now.");
        };
        String work = "RB".equals(position) ? "carries and targets" : "targets";
        String numbers = String.format(Locale.ROOT,
                "He went from %.1f %s a game to %.1f, and from %.1f points to %.1f.",
                growth.before().work(), work, growth.lately().work(), growth.before().points(),
                growth.lately().points());
        return new DraftNote(message, paragraphs(numbers, "He could still cool off though. "
                + (longTerm ? riser.nflRound().map(round -> odds(position, round)).orElse("I don't "
                        + "have an NFL draft round for him, so I can't say how often players like "
                        + "him last.")
                        : "That's only %d games so far.".formatted(growth.games()))));
    }

    private static String odds(String position, int nflRound) {
        HitRate rate = HitRate.of(position, nflRound);
        String players = brief(position);
        String odds = "%ss drafted in %s like him %s.".formatted(
                Character.toUpperCase(players.charAt(0)) + players.substring(1), rate.rounds(),
                rate.rare() ? "almost never turn into starters"
                        : "turn into starters " + rate.howOften());
        return rate.smallGroup() ? odds + " That's from only %d players, so treat it as a lean."
                .formatted(rate.drafted()) : odds;
    }

    private static String team(String code) {
        return TeamNames.city(code).map(city -> city + " has")
                .orElseGet(() -> "The " + TeamNames.nickname(code) + " have");
    }

    /** @param underway true once some games have been played this season */
    static DraftNote tooFewGames(boolean underway) {
        return new DraftNote(paragraphs("<b>It's too early to say which rookies are on the way "
                + "up.</b>", underway ? "They haven't played enough games yet to tell a bigger "
                + "role from a good week." : "I go by how much they get the ball, and there aren't "
                + "any games to look at yet.",
                "Ask me again after week %d.".formatted(RoleGrowth.FIRST_WEEK)),
                "I compare a rookie's last six weeks with the games he played before that.");
    }

    static DraftNote rookiesUnknown() {
        return new DraftNote("""
                <b>I can't tell which rookies are on the way up right now.</b>

                I have their stats, but I couldn't match them to the players in your league.

                Ask me again in a few hours.""",
                "Your league and the stats list players under different ids, and the list that "
                        + "connects them hasn't arrived yet.");
    }

    static DraftNote needsUnknown() {
        return new DraftNote("""
                <b>I can't tell which rookies would help you right now.</b>

                I compare your team with the rest of your league by what players are worth in \
                trades, and I couldn't get that today.

                Ask me again tomorrow.""",
                "I check trade values once a day, and I don't have an older list to go by.");
    }

    /** @param risers the rookies on the way up at positions he isn't short at */
    static DraftNote nobody(List<RisingRookies.Riser> risers) {
        Optional<RisingRookies.Riser> other = risers.stream().findFirst();
        return new DraftNote(paragraphs("<b>I wouldn't trade for a rookie right now.</b>",
                other.map(riser -> "The ones getting the ball more play positions where you're "
                        + "already fine.").orElse("None of them has been getting the ball a lot "
                        + "more lately."),
                "Ask me again in a week or two."),
                other.map(riser -> "%s is the best of them, and he's a %s.".formatted(
                        TelegramHtml.escape(riser.player().fullName()),
                        position(riser.player().position())))
                        .orElse("I look for a rookie getting the ball at least half again as much "
                                + "over the last six weeks as he did before."));
    }
}
