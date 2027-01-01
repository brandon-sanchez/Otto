package otto.ask;

import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.util.StringUtils;

import otto.advice.Ordinal;
import otto.advice.Prose;
import otto.format.TelegramHtml;
import otto.odds.Chance;
import otto.odds.Outlook;
import otto.odds.Outlook.BigGame;
import otto.odds.PlayoffOdds;
import otto.odds.PlayoffRun;
import otto.odds.Standing;

/**
 * Writes whether the user makes the playoffs: the answer in bold on its own
 * line, then a plain reason and what to do about it. How the odds were worked
 * out waits for "why?", which never says the first answer again.
 */
final class PlayoffOddsWording {

    private static final String PARAGRAPH = "\n\n";
    private static final int LONG_SHOT = 2;
    private static final int COIN_FLIP = 5;

    private PlayoffOddsWording() {
    }

    /** What a team that is probably out can do now for next year. */
    sealed interface NextYear {

        record TradesClosed() implements NextYear {
        }

        /** @param veteran the older starter to sell, when the user has one */
        record Sell(Optional<String> veteran, Deadline deadline) implements NextYear {
        }

        enum Deadline {
            NONE, AHEAD, THIS_WEEK
        }
    }

    /**
     * @param longTerm whether players carry over to next season
     * @param nextYear asked only when it is needed, since it reads the market
     */
    static String write(Outlook outlook, boolean longTerm, Supplier<NextYear> nextYear) {
        return switch (outlook) {
            case Outlook.NotDrafted(Optional<Outlook.Untried> untried) -> answer(
                    "Your league hasn't drafted yet.",
                    untried.isPresent() ? "Ask me again once your season's going and I'll tell "
                            + "you where you stand."
                            : "Ask me again after week %d and I can give you real odds.".formatted(
                                    PlayoffOdds.FIRST_TESTED_WEEK));
            case Outlook.NotStarted(int firstWeek) -> answer("Your league hasn't started yet.",
                    "Its first games are in week %d.".formatted(firstWeek),
                    "Ask me again after week %d and I'll tell you where you stand.".formatted(
                            firstWeek));
            case Outlook.SeasonOver over -> seasonOver(over, longTerm);
            case Outlook.EveryoneMakesIt _ -> answer(
                    "You're in. Everyone in your league makes the playoffs.",
                    "You're only playing for your seed, so keep starting your best lineup.");
            case Outlook.Clinched _ -> answer("You're in. You've clinched a playoff spot.",
                    "You're still playing for your seed though, so keep starting your best "
                            + "lineup.");
            case Outlook.Eliminated _ -> answer("You can't make the playoffs anymore.",
                    longTerm ? thisIsForNextYear(nextYear.get())
                            : "You can still ruin someone else's season though, so keep setting "
                                    + "your lineup.");
            case Outlook.TooEarly(Standing standing, int weeks) -> answer(
                    "It's too early for me to say.",
                    switch (weeks) {
                        case 0 -> "Nobody in your league has played a game yet.";
                        case 1 -> "You're %s, and one game doesn't tell me enough yet."
                                .formatted(record(standing));
                        default -> "You're %s, and %s games don't tell me enough yet."
                                .formatted(record(standing), Prose.count(weeks));
                    },
                    "Ask me again after week %d.".formatted(PlayoffOdds.FIRST_TESTED_WEEK));
            case Outlook.Untested(Outlook.Untried why, Standing standing) -> answer(
                    "I can't give you good odds in this league.", untested(why),
                    why == Outlook.Untried.DIVISIONS ? byRecordAlone(standing)
                            : whereYouStand(standing));
            case Outlook.AwaitingScores(int week) -> answer(
                    "I'm still waiting on week %d's scores.".formatted(week),
                    "Sleeper hasn't added them to your league's standings yet, and I need those "
                            + "first.", "Ask me again in a few hours.");
            case Outlook.MissingData(Optional<Standing> standing) -> answer(
                    "I can't work out your odds right now.",
                    "I couldn't get everything I need from Sleeper.",
                    standing.map(PlayoffOddsWording::whereYouStand).orElse(""),
                    "Ask me again in a few minutes.");
            case Outlook.Odds odds -> odds(odds, longTerm, nextYear);
        };
    }

    private static String odds(Outlook.Odds odds, boolean longTerm,
            Supplier<NextYear> nextYear) {
        Chance chance = odds.chance();
        boolean longShot = chance.outOfTen() <= LONG_SHOT;
        String reason = odds.bigGame().map(game -> bigGame(game, chance))
                .orElseGet(() -> standingNow(odds.standing()));
        return answer("%s You make it %s.".formatted(verdict(chance), chance.words()),
                longShot && longTerm ? thisIsForNextYear(nextYear.get()) : reason,
                longShot && !longTerm ? "You need wins right away, so I'd take some chances. Go "
                        + "for players who can help you this week, not ones you'd have to "
                        + "wait on." : "",
                odds.weekUnderway() ? "I'm not counting this week's games until they're all "
                        + "done." : "");
    }

    private static String verdict(Chance chance) {
        if (chance.nearlyCertain()) {
            return "Almost certainly.";
        }
        if (chance.nearlyNone()) {
            return "It would take a lot.";
        }
        if (chance.outOfTen() > COIN_FLIP) {
            return "Probably.";
        }
        if (chance.outOfTen() == COIN_FLIP) {
            return "It's a coin flip.";
        }
        return chance.outOfTen() <= LONG_SHOT ? "It's not looking good." : "Maybe.";
    }

    private static String bigGame(BigGame game, Chance now) {
        String when = switch (game.weeksAway()) {
            case 0 -> "This week";
            case 1 -> "Next week";
            default -> "Week " + game.week();
        };
        String won = game.ifWon().nearlyCertain() ? "Win and you're almost certainly in."
                : "Win and %s about %d out of 10.".formatted(
                        game.ifWon().outOfTen() == now.outOfTen() ? "it's still" : "you're up to",
                        game.ifWon().outOfTen());
        String lost = game.ifLost().nearlyNone() ? "Lose and you're all but out."
                : "Lose and it's %s %d.".formatted(
                        game.ifLost().outOfTen() == now.outOfTen() ? "still about" : "closer to",
                        game.ifLost().outOfTen());
        return "%s against %s is the big one. %s %s".formatted(when,
                TelegramHtml.escape(game.opponent()), won, lost);
    }

    private static String thisIsForNextYear(NextYear nextYear) {
        return "I'd start thinking about next year. " + switch (nextYear) {
            case NextYear.TradesClosed _ -> "You can't trade anymore, so I'd use your open spots "
                    + "on young players you could keep.";
            case NextYear.Sell(Optional<String> veteran, NextYear.Deadline deadline) -> {
                String until = switch (deadline) {
                    case NONE -> "";
                    case AHEAD -> "before your trade deadline";
                    case THIS_WEEK -> "before trades close this week";
                };
                yield veteran.map(name -> ("%s could help someone who's trying to win now, so see "
                                + "what you can get for him%s.").formatted(
                                        TelegramHtml.escape(name),
                                        until.isEmpty() ? "" : " " + until))
                        .orElseGet(() -> (until.isEmpty() ? "See" : StringUtils.capitalize(until)
                                + ", see") + " who'd give you someone younger for a player you "
                                + "won't need by then.");
            }
        };
    }

    private static String untested(Outlook.Untried why) {
        String different = switch (why) {
            case DIVISIONS -> "It has divisions";
            case BEST_BALL -> "It's best ball";
            case MEDIAN_GAMES -> "It gives everyone an extra win or loss every week";
            case ODD_TEAMS -> "It has an odd number of teams";
            case LATE_START -> "It started after week 1";
            case UNKNOWN_SLOTS -> "It has lineup spots most leagues don't";
            case CHANGED_RESULTS -> "Some of the wins and losses don't match the scores I see";
        };
        return different + (why == Outlook.Untried.CHANGED_RESULTS
                ? ", so my numbers would be off."
                : ", and I haven't tested my odds on leagues like that yet.");
    }

    private static String whereYouStand(Standing standing) {
        if (standing.record().games() == 0) {
            return "";
        }
        String hope = standing.games() > 0 && standing.inASpot() ? "you're in good shape"
                : -standing.games() <= standing.gamesLeft() ? "you're still in it" : "";
        return "You're %s with %s to play%s.".formatted(gap(standing),
                Prose.count(standing.gamesLeft()), hope.isEmpty() ? ", so you'd need a lot of help"
                        : " though, so " + hope);
    }

    /** Says nothing of playoff spots, because a division winner can hold one from anywhere. */
    private static String byRecordAlone(Standing standing) {
        return standing.record().games() == 0 ? ""
                : "By record alone you're %s of %d, with %s to play.".formatted(
                        Ordinal.of(standing.seed()), standing.teams(),
                        Prose.count(standing.gamesLeft()));
    }

    private static String standingNow(Standing standing) {
        return "You're %s and %s, with %s to play.".formatted(record(standing), gap(standing),
                Prose.count(standing.gamesLeft()));
    }

    private static String gap(Standing standing) {
        if (standing.games() == 0) {
            return standing.inASpot() ? "in a playoff spot on points"
                    : "just out of a playoff spot on points";
        }
        return standing.inASpot() ? games(standing.games()) + " ahead of the first team out"
                : games(-standing.games()) + " out of the last spot";
    }

    private static String games(double count) {
        int whole = (int) count;
        if (count > whole) {
            return whole == 0 ? "half a game" : Prose.count(whole) + " and a half games";
        }
        return Prose.count(whole) + (whole == 1 ? " game" : " games");
    }

    private static String seasonOver(Outlook.SeasonOver over, boolean longTerm) {
        Standing standing = over.standing();
        String finished = "You finished %s".formatted(record(standing));
        return switch (over.run()) {
            case PlayoffRun.Playing(Optional<Integer> place, Optional<String> opponent,
                    boolean forTheTitle) -> {
                String headline = place.map(playedFor -> playedFor == 1 ? "You're in the final."
                                : "You're playing for %s place.".formatted(Ordinal.of(playedFor)))
                        .orElse(forTheTitle ? "You made the playoffs, and you're still in it."
                                : "You can't win the title this year, but you're still playing.");
                yield answer(headline, opponent
                        .map(name -> "You're up against %s, so ask me who to start and I'll go "
                                .formatted(TelegramHtml.escape(name)) + "through your lineup.")
                        .orElse("I don't know who you play next yet."));
            }
            case PlayoffRun.Placed(int place, Optional<String> opponent) -> answer(
                    place == 1 ? "You won your league!"
                            : "You made the playoffs and finished %s.".formatted(
                                    Ordinal.of(place)),
                    opponent.map(name -> (place % 2 == 1 ? "You beat %s in your last game."
                            : "%s beat you in your last game.").formatted(
                                    TelegramHtml.escape(name))).orElse(""));
            case PlayoffRun.KnockedOut(Optional<String> by) -> answer(
                    "You made the playoffs, but you're out.",
                    by.map(name -> TelegramHtml.escape(name) + " knocked you out.").orElse(""));
            case PlayoffRun.Beaten(Optional<String> by) -> answer(
                    "You can't win the title this year.",
                    by.map(name -> TelegramHtml.escape(name) + " beat you").orElse(
                            "You lost your last game") + ", and I can't tell yet if you have "
                            + "another game.",
                    "Ask me again once your league's next round is set.");
            case PlayoffRun.Missed _ -> answer("You missed the playoffs this year.",
                    finished + (over.standingsDecide() ? missedBy(standing) : "."),
                    longTerm ? "If you want to get started on next year, ask me where your team "
                            + "is thin." : "");
            case PlayoffRun.Unknown _ -> answer("The regular season is over.",
                    "%s, %s of %d teams. I can't see your playoff bracket yet, so I can't say "
                            .formatted(finished, Ordinal.of(standing.seed()), standing.teams())
                            + "more than that.");
        };
    }

    private static String missedBy(Standing standing) {
        if (standing.inASpot()) {
            return ".";
        }
        return standing.games() == 0 ? ", the same as the last team in, but they scored more."
                : ", %s behind the last team in.".formatted(games(-standing.games()));
    }

    static String why(Outlook outlook) {
        return switch (outlook) {
            case Outlook.NotDrafted(Optional<Outlook.Untried> untried) ->
                    untried.map(PlayoffOddsWording::whyItMatters).orElseGet(
                            PlayoffOddsWording::whyWait);
            case Outlook.NotStarted _ -> "I can't give you odds even then. I've only tested them "
                    + "on leagues that start in week 1.";
            case Outlook.TooEarly _ -> whyWait();
            case Outlook.SeasonOver(Standing standing, _, boolean standingsDecide) ->
                    (standingsDecide ? "The top %d got in.".formatted(standing.playoffTeams())
                            : "Your league has divisions, so the best records don't always get "
                                    + "in.") + String.format(Locale.US,
                                            " You were %s of %d teams, with %,.1f points.",
                                            Ordinal.of(standing.seed()), standing.teams(),
                                            standing.record().pointsFor());
            case Outlook.EveryoneMakesIt(int teams) -> "There are %d teams and a spot for each."
                    .formatted(teams);
            case Outlook.Clinched(Standing standing) -> "Even if you lose out, fewer than %d "
                    .formatted(standing.playoffTeams()) + "teams can catch you.";
            case Outlook.Eliminated(Standing standing) -> "Even if you win out, at least %d "
                    .formatted(standing.playoffTeams()) + "teams already have more wins than "
                    + "you'd end up with.";
            case Outlook.Untested(Outlook.Untried why, _) -> whyItMatters(why);
            case Outlook.AwaitingScores _ -> "One week can change who's in and who's out, so odds "
                    + "from the old standings would be wrong.";
            case Outlook.MissingData _ -> "I need your league's whole schedule, the last few "
                    + "weeks of projections and the NFL's bye weeks, and at least one of those "
                    + "didn't load.";
            case Outlook.Odds odds -> "I played out the rest of your schedule %,d times, and you %s."
                    .formatted(odds.runs(), timesIn(odds));
        };
    }

    private static String whyWait() {
        return "I've only tested my odds from week %d on. Before that, one good or bad week "
                .formatted(PlayoffOdds.FIRST_TESTED_WEEK) + "counts for too much.";
    }

    private static String timesIn(Outlook.Odds odds) {
        int top = odds.standing().playoffTeams();
        int misses = odds.runs() - odds.timesIn();
        if (odds.timesIn() == 0) {
            return "never finished in the top %d".formatted(top);
        }
        if (misses == 0) {
            return "finished in the top %d every time".formatted(top);
        }
        String times = Math.min(odds.timesIn(), misses) < 100
                ? misses < 100 ? "in all but %d of them".formatted(misses)
                        : "in only %d of them".formatted(odds.timesIn())
                : String.format(Locale.US, "in about %,d of them",
                        Math.round(odds.timesIn() / 100.0) * 100);
        return "finished in the top %d %s".formatted(top, times);
    }

    private static String whyItMatters(Outlook.Untried why) {
        return switch (why) {
            case DIVISIONS -> "Winning a division can get a team in with a worse record than "
                    + "yours, and my odds only look at wins and points.";
            case BEST_BALL -> "Sleeper picks your lineup after the games in best ball, so teams "
                    + "score differently than my odds expect.";
            case MEDIAN_GAMES -> "You get two results a week that way, and my odds only play out "
                    + "one.";
            case ODD_TEAMS -> "Someone sits out every week that way, and my odds need everyone "
                    + "to have an opponent.";
            case LATE_START -> "I tested on leagues that played every week from the start of the "
                    + "season.";
            case UNKNOWN_SLOTS -> "I can't project everyone you'd start there, so I'd get your "
                    + "scores wrong.";
            case CHANGED_RESULTS -> "That usually means your commissioner changed a result, and "
                    + "I'd be starting from the wrong records.";
        };
    }

    private static String record(Standing standing) {
        return LeagueAnalysis.record(standing.record());
    }

    private static String answer(String headline, String... paragraphs) {
        StringBuilder message = new StringBuilder(TelegramHtml.bold(headline));
        for (String paragraph : paragraphs) {
            if (!paragraph.isEmpty()) {
                message.append(PARAGRAPH).append(paragraph);
            }
        }
        return message.toString();
    }
}
