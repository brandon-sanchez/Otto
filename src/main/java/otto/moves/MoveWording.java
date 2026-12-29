package otto.moves;

import java.util.List;
import java.util.Locale;

import otto.advice.BundlePlayer;
import otto.format.TelegramHtml;
import otto.matchup.TeamNames;

/**
 * Writes roster move messages. Each opens with the action in bold and one
 * plain reason, then leaves a blank line before the next step. The numbers
 * behind it stay out of the message and go in the answer to "why?".
 */
final class MoveWording {

    private static final String PARAGRAPH = "\n\n";
    private static final String TRADE = "🔁 ";
    private static final String PICKUP = "➕ ";

    private static final double ABOUT_TWICE = 1.75;
    private static final double MORE_THAN_TWICE = 2.5;
    private static final double ABOUT_HALF = 0.6;

    private MoveWording() {
    }

    record Text(String message, String why) {
    }

    enum Room {
        OPEN_SPOT, HURT_PLAYER_TO_IR, DROP_HURT_PLAYER, DROP_SOMEONE
    }

    static Text justTraded(TradeEffect trade, boolean starting, boolean willCheckAgain) {
        String action = starting
                ? bold("Bench %s this week if you can.", trade.player())
                : bold("Keep %s on your bench this week.", trade.player());
        String next = "Don't drop him." + (willCheckAgain
                ? " I'll check again after his first game there."
                : "");
        return new Text(TRADE + action + " %s just traded for him, and I can't tell yet how much "
                .formatted(subject(trade.to())) + "they'll use him." + PARAGRAPH + next,
                "Players traded mid-season usually get less work at first. Since 2017 they've "
                        + "gone from about 10 targets and carries a game to 7 in their first "
                        + "two games.");
    }

    static Text firstGame(TradeEffect trade, boolean starting, TradeEffect.FirstGame verdict) {
        String player = trade.player();
        String oldTeam = at(trade.from());
        String newTeam = "his first game for " + object(trade.to());
        String message = switch (verdict) {
            case MORE_WORK -> start(player, starting)
                    + " He got more work in %s than he did %s.".formatted(newTeam, oldTeam);
            case SAME_WORK -> start(player, starting)
                    + " He got about as much work in %s as he did %s.".formatted(newTeam, oldTeam);
            case LESS_WORK -> bench(player, starting)
                    + " He got less work in %s than he did %s.".formatted(newTeam, oldTeam)
                    + PARAGRAPH + "Don't drop him yet. That was only one game.";
            case TOO_LITTLE_WORK -> bench(player, starting)
                    + " He didn't get enough work in %s to trust him yet.".formatted(newTeam)
                    + PARAGRAPH + "Don't drop him yet. That was only one game.";
        };
        Workload.Line game = trade.after().latest();
        Workload.Line before = trade.before().perGame();
        boolean back = trade.before().runningBack();
        return new Text(TRADE + message, "He had %s and scored %s in %s.".formatted(
                work(game, back), points(game.points()), newTeam) + PARAGRAPH
                + "He averaged %s and %s a game %s.".formatted(work(before, back),
                        points(before.points()), oldTeam));
    }

    private static String start(String player, boolean starting) {
        return bold(starting ? "Keep starting %s." : "You can start %s again.", player);
    }

    private static String bench(String player, boolean starting) {
        return bold(starting ? "Bench %s for now." : "Keep %s on your bench for now.", player);
    }

    static Text settled(TradeEffect trade, boolean starting) {
        double ratio = trade.pointsAfterOverBefore();
        String action = ratio > 1
                ? bold(starting ? "Keep starting %s." : "Think about starting %s.", trade.player())
                : bold(starting ? "Look for someone to start over %s." : "Keep %s on your bench.",
                        trade.player());
        return new Text(TRADE + action + " He's scoring %s since the trade to %s.".formatted(
                howMuch(ratio), object(trade.to())), beforeAndAfter(trade));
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

    static Text pickup(Backfill backfill, Room room) {
        String hurt = surname(backfill.hurt());
        String pickup = surname(backfill.pickup().player());
        String out = backfill.seasonOver()
                ? "can't play again this regular season."
                : "has to miss at least four games.";
        String makeRoom = switch (room) {
            case OPEN_SPOT -> "You have an open roster spot for him.";
            case HURT_PLAYER_TO_IR -> "Move %s to your IR spot, then use his roster spot on %s."
                    .formatted(hurt, pickup);
            case DROP_HURT_PLAYER -> "Drop %s to make room, because he can't help you again "
                    .formatted(hurt) + "this season.";
            case DROP_SOMEONE -> "You'll need to drop someone to make room for him.";
        };
        String message = PICKUP + bold("Pick up %s.", backfill.pickup().player())
                + " %s is on injured reserve and %s".formatted(
                        TelegramHtml.escape(backfill.hurt()), out)
                + PARAGRAPH + makeRoom + " " + split(backfill, hurt, pickup);
        return new Text(message, backfillWhy(backfill, pickup));
    }

    private static String split(Backfill backfill, String hurt, String pickup) {
        if (backfill.other().isEmpty()) {
            return "%s got most of the work without %s.".formatted(pickup, hurt);
        }
        String shared = "The %s split the work without %s, and %s ".formatted(
                TeamNames.nickname(backfill.team()), hurt, pickup);
        return shared + (backfill.pickup().line().points() > backfill.other().get().line().points()
                ? "did more with it."
                : "is still available.");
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
                backfill.other().isPresent() ? "the split" : "his role");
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

    private static String subject(String team) {
        return TeamNames.city(team).orElseGet(() -> "The " + TeamNames.nickname(team));
    }

    private static String object(String team) {
        return TeamNames.city(team).orElseGet(() -> "the " + TeamNames.nickname(team));
    }

    private static String at(String team) {
        return TeamNames.city(team).map(city -> "in " + city)
                .orElseGet(() -> "with the " + TeamNames.nickname(team));
    }
}
