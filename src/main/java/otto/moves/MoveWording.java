package otto.moves;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import otto.advice.BundlePlayer;
import otto.format.TelegramHtml;
import otto.matchup.TeamNames;
import otto.moves.Backfill.ThisWeek.HoldPickup;
import otto.moves.Backfill.ThisWeek.StartBenchPlayer;
import otto.moves.Backfill.ThisWeek.StartPickup;
import otto.moves.Backfill.ThisWeek.StartPickupOver;
import otto.nflverse.Transactions.Kind;
import otto.nflverse.Transactions.Move;

/**
 * Writes roster move messages. The action in bold, one plain reason and
 * the next step are each a paragraph of their own, so a user in a hurry can
 * read only the first. The numbers behind it stay out of the message and go in the answer to "why?".
 */
final class MoveWording {

    private static final String PARAGRAPH = "\n\n";
    private static final String TRADE = "🔁 ";
    private static final String PICKUP = "➕ ";

    private static final String ONLY_ONE_GAME =
            "Don't drop him yet though, because that was only one game.";

    private static final double ABOUT_TWICE = 1.75;
    private static final double MORE_THAN_TWICE = 2.5;
    private static final double ABOUT_HALF = 0.6;

    private MoveWording() {
    }

    record Text(String message, String why) {
    }

    enum Room {
        OPEN_SPOT, HURT_PLAYER_TO_IR, DROP_HIM, DROP_SOMEONE
    }

    /** The lineup change a trade message asks for, with each player's projection this week. */
    record Swap(String in, double inPoints, String out, double outPoints) {
    }

    static Text justTraded(TradeEffect trade, Swap swap) {
        String player = surname(trade.player());
        String next = "Don't drop %s though.".formatted(player) + (trade.comparable()
                ? " I'll text you if he's worth starting again."
                : "");
        return trade(swap, "%s was just traded to %s, so I'd wait and see how much they use him."
                        .formatted(player, object(trade.to())) + PARAGRAPH + next,
                "Players traded mid-season usually get less work at first. Since 2017 they've "
                        + "gone from about 10 targets and carries a game to 7 in their first "
                        + "two games.");
    }

    static Text firstGame(TradeEffect trade, TradeEffect.FirstGame verdict, Swap swap) {
        String player = surname(trade.player());
        String oldTeam = at(trade.from());
        String newTeam = "his first game for " + object(trade.to());
        String reason = switch (verdict) {
            case MORE_WORK -> "%s got more work in %s than he did %s.".formatted(player, newTeam,
                    oldTeam);
            case SAME_WORK -> "%s got about as much work in %s as he did %s.".formatted(player,
                    newTeam, oldTeam);
            case LESS_WORK -> "%s got less work in %s than he did %s.".formatted(player, newTeam,
                    oldTeam) + PARAGRAPH + ONLY_ONE_GAME;
            case TOO_LITTLE_WORK -> "%s didn't get much work in %s, so I'd sit him for now."
                    .formatted(player, newTeam) + PARAGRAPH + ONLY_ONE_GAME;
        };
        Workload.Line game = trade.after().latest();
        Workload.Line before = trade.before().perGame();
        boolean back = trade.before().runningBack();
        return trade(swap, reason, "%s had %s and scored %s in %s.".formatted(player,
                work(game, back), points(game.points()), newTeam) + PARAGRAPH
                + "He averaged %s and %s a game %s.".formatted(work(before, back),
                        points(before.points()), oldTeam));
    }

    static Text settled(TradeEffect trade, Swap swap) {
        return trade(swap, "%s has been scoring %s since he got traded to %s.".formatted(
                surname(trade.player()), howMuch(trade.pointsAfterOverBefore()),
                object(trade.to())), beforeAndAfter(trade));
    }

    private static Text trade(Swap swap, String reason, String why) {
        String action = TelegramHtml.bold("Start %s over %s this week.".formatted(swap.in(),
                swap.out()));
        return new Text(TRADE + action + PARAGRAPH + reason, why + PARAGRAPH
                + "This week, %s is projected for %s and %s for %s.".formatted(surname(swap.in()),
                        points(swap.inPoints()), surname(swap.out()), number(swap.outPoints())));
    }

    private static String howMuch(double ratio) {
        if (ratio >= MORE_THAN_TWICE) {
            return "more than twice as much";
        }
        if (ratio >= ABOUT_TWICE) {
            return "about twice as much";
        }
        if (ratio > 1) {
            return "more";
        }
        return ratio <= ABOUT_HALF ? "about half as much" : "less";
    }

    static String tradeEffect(TradeEffect trade) {
        String player = trade.player();
        String to = object(trade.to());
        int games = trade.after().count();
        if (games == 0) {
            return bold("%s hasn't played for " + to + " yet.", player)
                    + (trade.before().count() == 0 ? "" : PARAGRAPH + averaged(trade.before(),
                            "He averaged", trade.from()));
        }
        if (trade.before().count() == 0) {
            return bold("%s didn't play for " + object(trade.from())
                    + " this season, so there's nothing to compare.", player)
                    + PARAGRAPH + averaged(trade.after(), "He's averaging", trade.to());
        }
        String verdict;
        if (!trade.comparable() || games < TradeEffect.FEWEST_COMPARABLE_GAMES) {
            verdict = bold("It's too soon to say what the trade did for %s.", player);
        } else if (trade.helped()) {
            verdict = bold("The trade to " + to + " has helped %s.", player);
        } else if (trade.hurt()) {
            verdict = bold("The trade to " + to + " has hurt %s.", player);
        } else {
            verdict = bold("The trade to " + to + " hasn't changed much for %s.", player);
        }
        return verdict + PARAGRAPH + beforeAndAfter(trade);
    }

    static String behindTheTrade(TradeEffect trade, Production before, Production after) {
        return "He's averaging %s a game %s, and averaged %s %s before that.".formatted(
                gained(after), at(trade.to()), gained(before), at(trade.from()))
                + PARAGRAPH + "He's scored %s in %s for %s, after %s in %s for %s.".formatted(
                        counted(after.touchdowns(), "touchdown"), counted(after.games(), "game"),
                        object(trade.to()), before.touchdowns() == 0 ? "none" : before.touchdowns(),
                        counted(before.games(), "game"), object(trade.from()));
    }

    private static String gained(Production games) {
        String yards = counted(Math.round(games.yards()), "yard");
        long catches = Math.round(games.catches());
        return games.catchesFirst() ? "%d %s for %s".formatted(catches,
                catches == 1 ? "catch" : "catches", yards) : yards;
    }

    private static String counted(long count, String thing) {
        return "%s %s".formatted(count == 0 ? "no" : count, count == 1 ? thing : thing + "s");
    }

    private static String averaged(Workload games, String averages, String team) {
        Workload.Line line = games.perGame();
        return "%s %s%s a game %s.".formatted(averages,
                games.counted() ? work(line, games.runningBack()) + " and " : "",
                points(line.points()), at(team));
    }

    private static String beforeAndAfter(TradeEffect trade) {
        List<Workload.Game> games = trade.after().games();
        return games.size() < 2 ? change(trade)
                : change(trade) + PARAGRAPH + "He's had %s and %s in his last two.".formatted(
                        number(games.get(games.size() - 2).line().points()),
                        number(games.getLast().line().points()));
    }

    private static String change(TradeEffect trade) {
        Workload.Line before = trade.before().perGame();
        Workload.Line after = trade.after().perGame();
        String from = at(trade.from());
        String to = at(trade.to());
        String pointsBefore = number(before.points());
        String pointsAfter = number(after.points());
        if (!trade.before().counted()) {
            return "He went from %s points a game %s to %s %s.".formatted(pointsBefore, from,
                    pointsAfter, to);
        }
        boolean back = trade.before().runningBack();
        String workBefore = work(before, back);
        String workAfter = work(after, back);
        if (workBefore.equals(workAfter)) {
            return "He gets about %s a game, the same as %s. He went from %s points a game to %s."
                    .formatted(workAfter, from, pointsBefore, pointsAfter);
        }
        return "He went from %s a game %s to %s %s, and from %s points a game to %s.".formatted(
                workBefore, from, back ? workAfter : Math.round(after.targets()), to,
                pointsBefore, pointsAfter);
    }

    /**
     * @param finalWeek whether this is the league's last week of the season
     * @param playersCarryOver whether the user keeps players into next season
     */
    static Text pickup(Backfill backfill, Room room, boolean finalWeek,
            boolean playersCarryOver) {
        String pickup = surname(backfill.pickup().player());
        String out = backfill.outForSeason() ? "for the rest of the regular season"
                : "for at least four games";
        String nextYear = backfill.outForSeason() && playersCarryOver ? " until next year" : "";
        String advice = switch (room) {
            case OPEN_SPOT -> "I'd use your open roster spot on %s for now.".formatted(pickup);
            case HURT_PLAYER_TO_IR -> "I'd move him to your IR spot%s and add %s for now."
                    .formatted(nextYear, pickup);
            case DROP_HIM -> "I'd drop him and add %s for now.".formatted(pickup);
            case DROP_SOMEONE -> "I'd add %s for now. You'll need to drop someone to make room."
                    .formatted(pickup);
        };
        String message = PICKUP + bold("Pick up %s.", backfill.pickup().player())
                + PARAGRAPH + "%s is on injured reserve %s, so %s".formatted(
                        TelegramHtml.escape(backfill.hurt()), out, advice)
                + PARAGRAPH + thisWeek(backfill.thisWeek(), pickup,
                        finalWeek ? "next year" : "later");
        return new Text(message, backfillWhy(backfill, pickup));
    }

    private static String thisWeek(Backfill.ThisWeek plan, String pickup,
            String later) {
        String hold = "%s could turn into a starter or flex option %s".formatted(pickup, later);
        return switch (plan) {
            case StartPickup start -> ("I'd start %s in %s this week too, because you don't "
                    + "have a better option on your bench.").formatted(pickup,
                            spot(start.spot()));
            case StartPickupOver over -> "I'd start %s over %s this week too.".formatted(pickup,
                    TelegramHtml.escape(over.starter()));
            case StartBenchPlayer bench -> "%s, but this week I'd start %s. %s %s.".formatted(hold,
                    place(bench), surname(bench.player().player()),
                    bench.player().goodLately() ? "has had a couple of good games lately"
                            : "is the best fit on your bench");
            case HoldPickup _ -> hold + ", but I'd keep him on your bench this week.";
        };
    }

    private static String place(StartBenchPlayer bench) {
        String player = TelegramHtml.escape(bench.player().player());
        return bench.moved()
                .map(moved -> "%s in your %s spot and move %s to %s".formatted(player,
                        bench.slot().label(), TelegramHtml.escape(moved.starter()),
                        moved.to().label()))
                .orElseGet(() -> "%s in %s".formatted(player, spot(bench.open())));
    }

    private static String spot(Backfill.ThisWeek.Spot spot) {
        return spot.occupant().map(player -> surname(player) + "'s spot")
                .orElseGet(() -> "your empty %s spot".formatted(spot.slot().label()));
    }

    private static String backfillWhy(Backfill backfill, String pickup) {
        String when = backfill.lastWeek() ? "Last week" : "In week " + backfill.week();
        boolean back = backfill.runningBack();
        Workload.Line his = backfill.pickup().line();
        String games = backfill.other()
                .map(other -> "%s %s had %s for %s. %s had %s for %s.".formatted(when,
                        TelegramHtml.escape(other.player()), work(other.line(), back),
                        points(other.line().points()), pickup, work(his, back),
                        number(his.points())))
                .orElseGet(() -> "%s %s had %s for %s.".formatted(when, pickup, work(his, back),
                        points(his.points())));
        return games + PARAGRAPH + "That's only one game, so %s could change.".formatted(
                backfill.other().isPresent() ? "the split" : "his role")
                + PARAGRAPH + projection(pickup, backfill.projected(), backfill.rival());
    }

    private static String projection(String pickup, double projected,
            Optional<Backfill.Rival> rival) {
        return "This week, %s is projected for %s%s".formatted(pickup, points(projected),
                rival.map(MoveWording::rival).orElse("."));
    }

    /**
     * @param room {@link Room#DROP_HIM} to drop the user's player,
     *        or how a league that shouldn't drop him makes room
     */
    static Text takenOver(Takeover takeover, Backfill.ThisWeek thisWeek, Room room,
            boolean finalWeek, double projected, Optional<Backfill.Rival> against) {
        String loser = surname(takeover.name());
        String newcomer = surname(takeover.newcomer().fullName());
        boolean drop = room == Room.DROP_HIM;
        String action = drop
                ? bold("Drop " + takeover.name() + " for %s.", takeover.newcomer().fullName())
                : bold("Pick up %s.", takeover.newcomer().fullName());
        String advice = switch (room) {
            case OPEN_SPOT -> "I'd use your open roster spot on him.";
            case DROP_SOMEONE -> "I'd add him. You'll need to drop someone to make room.";
            case DROP_HIM, HURT_PLAYER_TO_IR -> "I'd make the swap now.";
        };
        String message = PICKUP + action + PARAGRAPH
                + "The %s signed %s and he's taken over %s's %s, so %s"
                .formatted(TeamNames.nickname(takeover.team()), newcomer, loser,
                        takeover.runningBack() ? "carries" : "targets", advice)
                + PARAGRAPH + thisWeek(thisWeek, newcomer, finalWeek ? "next year" : "later");
        boolean back = takeover.runningBack();
        String had = work(takeover.before().perGame(), back);
        return new Text(message, "%s has had %s a game with the %s. %s went from %s a game to %s."
                .formatted(newcomer, work(takeover.newcomers().perGame(), back),
                        TeamNames.nickname(takeover.team()), loser, had,
                        work(takeover.since().perGame(), back))
                + PARAGRAPH + projection(newcomer, projected, against));
    }

    static Text crowded(String name, int age, Outlooks.Season his, String newcomerName,
            Outlooks.Season newcomers, Move move, boolean back) {
        String player = surname(name);
        String newcomer = surname(newcomerName);
        String how = move.kind() == Kind.TRADED ? "traded for" : "signed";
        return new Text(TRADE + bold("See what you can get for %s.", name)
                + PARAGRAPH + "The %s %s %s, who will probably take a lot of his work.".formatted(
                        TeamNames.nickname(move.to()), how, TelegramHtml.escape(newcomerName))
                + " %s is %d, so I'd trade him before his value drops.".formatted(
                        player, age),
                "%s averaged %s a game last season, and %s averaged %d.".formatted(newcomer,
                        touches(newcomers, back), player, Math.round(his.workPerGame())));
    }

    static Text keep(String name, Outlooks.Season before, Outlooks.Season after, Move move,
            boolean back) {
        String joined = move.kind() == Kind.TRADED ? "got traded to" : "signed with";
        return new Text(TRADE + bold("Plan to keep %s.", name)
                + PARAGRAPH + ("He's been scoring %s since he %s %s, so I'd hold on to him for "
                        + "next year.")
                        .formatted(howMuch(after.pointsPerGame() / before.pointsPerGame()), joined,
                                object(move.to())),
                "He went from %s a game %s last season to %s, and from %s a game to %d."
                        .formatted(points(before.pointsPerGame()), at(before.team()),
                                number(after.pointsPerGame()), touches(before, back),
                                Math.round(after.workPerGame()))
                        + PARAGRAPH + "Those points are in full PPR scoring. I also checked what "
                        + "keeping him costs in your league, and he's still worth it.");
    }

    private static String touches(Outlooks.Season season, boolean back) {
        return Math.round(season.workPerGame()) + (back ? " carries and targets" : " targets");
    }

    private static String rival(Backfill.Rival rival) {
        String player = surname(rival.player());
        String projected = " and %s for %s.".formatted(player, number(rival.projected()));
        return projected + rival.recentAverage().stream()
                .mapToObj(average -> " %s has averaged %s over his last %s games.".formatted(player,
                        points(average), rival.recent().size() == 2 ? "two" : "three"))
                .findFirst().orElse("");
    }

    private static String work(Workload.Line line, boolean back) {
        long targets = Math.round(line.targets());
        long carries = Math.round(line.carries());
        String thrown = targets + (targets == 1 ? " target" : " targets");
        return back ? "%d %s and %s".formatted(carries, carries == 1 ? "carry" : "carries", thrown)
                : thrown;
    }

    private static String points(double points) {
        return number(points) + " points";
    }

    private static String number(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static String surname(String fullName) {
        return TelegramHtml.escape(BundlePlayer.surname(fullName));
    }

    private static String bold(String action, String player) {
        return TelegramHtml.bold(withOnePeriod(action.formatted(player)));
    }

    private static String withOnePeriod(String sentence) {
        return sentence.endsWith("..") ? sentence.substring(0, sentence.length() - 1) : sentence;
    }

    private static String object(String team) {
        return TeamNames.city(team).orElseGet(() -> "the " + TeamNames.nickname(team));
    }

    private static String at(String team) {
        return TeamNames.city(team).map(city -> "in " + city)
                .orElseGet(() -> "with the " + TeamNames.nickname(team));
    }
}
