package otto.recap;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

import otto.advice.Ordinal;
import otto.directory.PlayerHealth;
import otto.format.Sentence;
import otto.format.TelegramHtml;
import otto.matchup.Position;
import otto.nflverse.PlayerUsage.Game;
import otto.nflverse.PlayerUsage.Passes;
import otto.recap.BadWeeks.Cause;
import otto.recap.PlayerWeek.Place;
import otto.recap.Role.Trend;

/**
 * Writes what a bad week means: what to do or who to blame in bold, one plain
 * reason, then what his role says about next week. The "why?" adds the season
 * behind it.
 */
final class BadWeekWording {

    private static final String PARAGRAPH = "\n\n";
    private static final int PLENTY = 6;
    private static final int DROPS_A_LOT = 2;
    private static final double USUAL = 0.75;
    private static final double CLEARLY_BELOW = 0.05;
    private static final double WORTH_SAYING = 0.5;
    private static final int OFTEN_CONTESTED = 3;
    private static final int A_REAL_WORKLOAD = 8;
    private static final double SHORT_CARRY = 3.5;

    private BadWeekWording() {
    }

    /**
     * @param stats what he recorded that week, by Sleeper's stat keys
     * @param week the passes to him, or from him for a quarterback; empty when
     *        FTN hasn't charted the game
     * @param otherGames the same over his other charted games
     * @param typicalShare the share of passes that are catchable for the middle
     *        player at his position
     * @param usualWork his average targets in his other games, with carries for a back
     */
    record Facts(PlayerWeek asked, Game game, Map<String, Double> stats, Optional<Passes> week,
            Passes otherGames, OptionalDouble typicalShare, Role role, OptionalDouble usualWork,
            OptionalDouble usualSnapShare) {

        int stat(String key) {
            return stats.getOrDefault(key, 0.0).intValue();
        }

        Passes season() {
            return week.map(otherGames::plus).orElse(otherGames);
        }
    }

    static Explanation write(Facts facts, Cause cause) {
        List<String> message = new ArrayList<>();
        message.add(TelegramHtml.bold(Sentence.end(headline(facts, cause))));
        message.addAll(reason(facts, cause));
        return new Explanation(String.join(PARAGRAPH, message), why(facts, cause));
    }

    private static String headline(Facts facts, Cause cause) {
        PlayerWeek asked = facts.asked();
        String player = asked.player();
        boolean trusted = trusted(facts);
        return switch (cause) {
            case PASSES -> !standByHim(facts) ? "That one wasn't on " + player
                    : asked.place() == Place.STARTING ? "Keep starting " + player
                            : "Don't give up on " + player;
            case DROPS -> !trusted ? "That one was on him."
                    : asked.place() == Place.STARTING
                            ? "That one was on him, but don't bench him for it."
                            : "That one was on him, but I wouldn't hold it against him.";
            case DROPS_AND_PASSES -> "It was partly him and partly the passes.";
            case HIS_THROWS -> standByHim(facts)
                    ? "That one was on him, but I wouldn't bench him over one game."
                    : "That one was on him.";
            case RECEIVERS_DROPPED -> "That one wasn't all on " + player;
            case QUIET -> asked.position() == Position.RB
                    ? "He didn't get the ball much that week."
                    : "They didn't throw to him much that week.";
            case BARELY_PLAYED -> "He barely played that week.";
            case GOOD_WEEK, BETTER_THAN_USUAL -> "That wasn't a bad week for " + player;
            case NOT_CHARTED -> asked.position() == Position.QB
                    ? "I can't tell yet if it was him or his receivers."
                    : "I can't tell yet if it was him or the passes.";
            case NOTHING_STANDS_OUT -> asked.position() == Position.RB
                    && facts.stat("rush_att") >= A_REAL_WORKLOAD
                    && facts.stat("rush_yd") < SHORT_CARRY * facts.stat("rush_att")
                    ? "He got the ball, but it didn't go anywhere."
                    : asked.position() == Position.WR || asked.position() == Position.TE
                            ? "I can't pin that one on him or the passes."
                            : "Nothing stands out about that one.";
        };
    }

    private static List<String> reason(Facts facts, Cause cause) {
        Passes week = facts.week().orElse(null);
        String next = next(facts, cause);
        return switch (cause) {
            case PASSES -> List.of((standByHim(facts) ? "That one wasn't on him. " : "")
                    + "He got %s, but %s.".formatted(
                            count(week.passes(), "target"), catchable(week)), next);
            case DROPS -> List.of("He dropped %s, and %s catchable. %s".formatted(
                    count(week.dropped(), "pass"), week.catchable() == week.passes()
                            ? "all %d of his targets were".formatted(week.passes())
                            : "%d of his %d targets were".formatted(week.catchable(),
                                    week.passes()), afterDrops(facts, next)));
            case DROPS_AND_PASSES -> List.of("He dropped %s, but only %d of his %d targets were "
                    .formatted(count(week.dropped(), "pass"), week.catchable(), week.passes())
                    + "catchable to begin with.", next);
            case HIS_THROWS -> {
                String throwing = threwItAway(facts)
                        ? "He threw %d interceptions.".formatted(facts.stat("pass_int"))
                        : "Only " + hisThrows(facts, week);
                yield standByHim(facts) ? List.of(throwing) : List.of(throwing, next);
            }
            case RECEIVERS_DROPPED -> List.of("His receivers dropped %s.".formatted(
                    count(week.dropped(), "pass")), next);
            case QUIET -> List.of("He got %s, and he averages about %.0f in his other games."
                    .formatted(work(facts), facts.usualWork().orElseThrow()), next);
            case BARELY_PLAYED -> List.of(("He was on the field for %s of the snaps, and he's "
                    + "usually around %s.").formatted(percent(facts.game().snaps().share()),
                            percent(facts.usualSnapShare().orElseThrow())), next);
            case GOOD_WEEK -> List.of("He scored %.1f points, which was %s among %s that week."
                    .formatted(facts.asked().points().orElseThrow(),
                            Ordinal.of(facts.asked().finish().orElseThrow()),
                            facts.asked().position().plural()));
            case BETTER_THAN_USUAL -> List.of(pointsBesideUsual(facts).orElseThrow(), next);
            case NOT_CHARTED -> notCharted(facts, facts.stat("rec_tgt"), next);
            case NOTHING_STANDS_OUT -> List.of(nothingStandsOut(facts), next);
        };
    }

    private static String catchable(Passes week) {
        if (week.catchable() == 0) {
            return "none of them were catchable";
        }
        String only = "only %d %s catchable and he caught ".formatted(week.catchable(),
                week.catchable() == 1 ? "was" : "were");
        if (week.caught() >= week.catchable()) {
            return only + (week.catchable() == 1 ? "it" : "all " + week.catchable());
        }
        return only + (week.caught() == 0 ? "none of them"
                : "%d of them".formatted(week.caught()));
    }

    private static boolean threwItAway(Facts facts) {
        return facts.stat("pass_int") >= BadWeeks.THREW_IT_AWAY;
    }

    private static String hisThrows(Facts facts, Passes week) {
        return "%s of his passes were catchable, and he's usually around %s.".formatted(
                percent(week.catchableShare()), percent(facts.otherGames().catchableShare()));
    }

    private static String afterDrops(Facts facts, String next) {
        boolean his = facts.asked().place() != Place.NOT_ON_TEAM;
        if (trusted(facts)) {
            return "Drops come and go though, so " + (his ? "I'd give him another shot."
                    : "I wouldn't read much into it.");
        }
        return "Drops come and go, so that wouldn't worry me on its own. " + next;
    }

    private static List<String> notCharted(Facts facts, int targets, String next) {
        List<String> reason = new ArrayList<>();
        if (facts.asked().position() == Position.QB) {
            pointsBesideUsual(facts).ifPresent(reason::add);
        } else if (targets >= USUAL * facts.usualWork().orElse(targets) && targets > 0) {
            reason.add("They still threw to him %s%s.".formatted(times(targets), trusted(facts)
                    ? ", so I wouldn't panic" : ""));
        } else {
            reason.add(targets == 0 ? "They didn't throw to him at all."
                    : "They only threw to him %s, so it may just have been a quiet week.".formatted(
                            times(targets)));
        }
        if (!trusted(facts)) {
            reason.add(next);
        }
        String them = facts.asked().position() == Position.QB
                ? "how many of his passes were catchable"
                : targets == 1 ? "if he could've caught it"
                        : "how many of those he could've caught";
        if (targets > 0 || facts.asked().position() == Position.QB) {
            reason.add(facts.asked().justPlayed()
                    ? "I should know %s in a day or two, so ask me again then.".formatted(them)
                    : "I still don't know %s, so I can't say more than that.".formatted(them));
        }
        return reason;
    }

    private static String nothingStandsOut(Facts facts) {
        return switch (facts.asked().position()) {
            case RB -> "He had %s for %s%s.%s".formatted(count(facts.stat("rush_att"), "carry"),
                    count(facts.stat("rush_yd"), "yard"),
                    facts.stat("rec_tgt") == 0 ? "" : " and caught %d of %s".formatted(
                            facts.stat("rec"), count(facts.stat("rec_tgt"), "pass")),
                    lostFumble(facts));
            case QB -> passing(facts) + lostFumble(facts);
            case WR, TE -> facts.week().filter(week -> week.passes() > 0)
                    .map(week -> theyThrewToHim(week) + lostFumble(facts))
                    .orElse("They didn't throw to him at all.");
        };
    }

    private static String passing(Facts facts) {
        return "He threw for %s and %s.".formatted(count(facts.stat("pass_yd"), "yard"),
                facts.stat("pass_td") == 0 ? "no touchdowns"
                        : count(facts.stat("pass_td"), "touchdown"));
    }

    private static String theyThrewToHim(Passes week) {
        if (week.passes() == 1) {
            return "They only threw to him once, and he %s.".formatted(
                    week.caught() == 1 ? "caught it" : week.catchable() == 1
                            ? "didn't catch it" : "couldn't have caught it");
        }
        if (week.catchable() == 0) {
            return "None of his %d targets were catchable.".formatted(week.passes());
        }
        String targets = week.catchable() == week.passes()
                ? "All %d of his targets were catchable".formatted(week.passes())
                : "%d of his %d targets %s catchable".formatted(week.catchable(), week.passes(),
                        week.catchable() == 1 ? "was" : "were");
        return targets + (week.caught() == 0 ? ", but he didn't catch %s.".formatted(
                        week.catchable() == 1 ? "it" : "any")
                : week.catchable() == 1 ? " and he caught it."
                : week.caught() < week.catchable()
                        ? " and he caught %d.".formatted(week.caught())
                        : week.catchable() == week.passes() ? " and he caught them all."
                                : " and he caught all %d.".formatted(week.caught()));
    }

    private static String lostFumble(Facts facts) {
        return facts.stat("fum_lost") == 0 ? "" : " He also lost a fumble.";
    }

    private static String next(Facts facts, Cause cause) {
        PlayerWeek asked = facts.asked();
        boolean his = asked.place() != Place.NOT_ON_TEAM;
        if (his && hurt(asked.health())) {
            return asked.health().rulesOutPlaying()
                    ? "He's out right now, so ask me if you should hold on to him."
                    : "He's %s right now, so check on him before you start him.".formatted(
                            switch (asked.health()) {
                                case QUESTIONABLE -> "Questionable";
                                case DOUBTFUL -> "Doubtful";
                                default -> "on the injury report";
                            });
        }
        boolean back = asked.position() == Position.RB;
        boolean littleWork = cause == Cause.QUIET || cause == Cause.BARELY_PLAYED;
        String count = (littleWork ? "" : " though") + ", so I wouldn't count on him every week.";
        return switch (facts.role().trend()) {
            case NOT_PLAYING -> "He hasn't played since week %d, so I wouldn't count on him."
                    .formatted(facts.role().lastPlayed().orElseThrow());
            case BACKUP -> ("Someone else did most of the throwing in week %d, so I wouldn't count "
                    + "on him until he's starting again.")
                    .formatted(facts.role().lastPlayed().orElseThrow());
            case SHRINKING -> (back ? "He's been getting the ball less lately"
                    : "He's been getting fewer passes lately") + count;
            case SMALL -> (back ? "He doesn't get the ball much to begin with"
                    : "He doesn't get many passes to begin with") + count;
            case STEADY -> {
                if (littleWork) {
                    yield "One quiet week isn't a trend, so I wouldn't worry yet.";
                }
                if (asked.position() == Position.QB) {
                    yield "I wouldn't change anything over one week.";
                }
                int work = BadWeeks.work(facts.game().volume(), asked.position());
                yield back ? "He's still getting his usual share of the work, so I wouldn't worry."
                        : work >= PLENTY && work >= USUAL * facts.usualWork().orElse(work)
                                ? "They're still throwing to him plenty, so I wouldn't worry."
                                : "He's still getting his usual share of the passes, so I "
                                        + "wouldn't worry.";
            }
        };
    }

    private static boolean trusted(Facts facts) {
        return facts.role().trend() == Trend.STEADY
                && (facts.asked().place() == Place.NOT_ON_TEAM || !hurt(facts.asked().health()));
    }

    private static boolean standByHim(Facts facts) {
        return trusted(facts) && facts.asked().place() != Place.NOT_ON_TEAM
                && (facts.asked().position() != Position.QB
                        || facts.asked().place() == Place.STARTING);
    }

    private static boolean hurt(PlayerHealth health) {
        return health.isWorseThan(PlayerHealth.PROBABLE);
    }

    private static String why(Facts facts, Cause cause) {
        List<String> why = new ArrayList<>();
        Passes week = facts.week().orElse(null);
        switch (cause) {
            case PASSES, DROPS_AND_PASSES -> why.add(catchableAllYear(facts));
            case DROPS -> {
                int others = facts.otherGames().dropped();
                why.add(others == 0 ? "He hasn't dropped another pass all year."
                        : others > DROPS_A_LOT * week.dropped()
                                ? "He's dropped %d others this year too.".formatted(others)
                                : "He's only dropped %d %s all year.".formatted(others,
                                        others == 1 ? "other" : "others"));
                if (facts.asked().position() != Position.RB) {
                    why.add("I also looked at receivers and tight ends since 2023, and dropping a "
                            + "lot of passes early in a season didn't mean they'd keep doing it.");
                }
            }
            case HIS_THROWS -> {
                if (week != null && threwItAway(facts) && facts.otherGames().passes() > 0) {
                    why.add(hisThrows(facts, week));
                }
            }
            case RECEIVERS_DROPPED -> why.add("%s of his passes were catchable.".formatted(
                    percent(week.catchableShare())));
            case NOT_CHARTED -> why.add("I need someone to have gone through every throw in that "
                    + "game, and that hasn't happened yet.");
            case NOTHING_STANDS_OUT -> {
                if (facts.asked().position() == Position.QB) {
                    if (week != null && facts.otherGames().passes() > 0) {
                        why.add(hisThrows(facts, week));
                    }
                    break;
                }
                if (week != null && week.contested() >= OFTEN_CONTESTED) {
                    why.add("A defender was right there on %d of the passes to him.".formatted(
                            week.contested()));
                }
                afterTheCatch(facts).ifPresent(why::add);
            }
            case GOOD_WEEK -> facts.asked().usual().ifPresent(usual ->
                    why.add("He averages %.1f points in his other games.".formatted(usual)));
            case BETTER_THAN_USUAL -> {
                if (facts.asked().worthStarting() && facts.asked().finish().isPresent()) {
                    why.add("That was %s among %s that week.".formatted(
                            Ordinal.of(facts.asked().finish().getAsInt()),
                            facts.asked().position().plural()));
                }
                if (facts.asked().position() == Position.QB) {
                    why.add(passing(facts));
                }
            }
            case QUIET, BARELY_PLAYED -> {
            }
        }
        share(facts, cause).ifPresent(why::add);
        if (why.isEmpty() && cause != Cause.BETTER_THAN_USUAL) {
            pointsBesideUsual(facts).ifPresent(why::add);
        }
        return why.isEmpty() ? "That's all I have on that one." : String.join(PARAGRAPH, why);
    }

    private static Optional<String> pointsBesideUsual(Facts facts) {
        PlayerWeek asked = facts.asked();
        return asked.points().isEmpty() ? Optional.empty()
                : Optional.of("He scored %.1f points%s.".formatted(asked.points().getAsDouble(),
                        asked.usual().isEmpty() ? "" : ", and he averages %.1f in his other games"
                                .formatted(asked.usual().getAsDouble())));
    }

    private static String catchableAllYear(Facts facts) {
        String his = percent(facts.season().catchableShare());
        String others = facts.asked().position() == Position.WR ? "receivers"
                : facts.asked().position().plural();
        if (facts.typicalShare().isEmpty()) {
            return "This season %s of his targets have been catchable. It's too early to say how "
                    .formatted(his) + "that compares with other " + others + ".";
        }
        double typical = facts.typicalShare().getAsDouble();
        String compared = "most %s are around %s.".formatted(others, percent(typical));
        return facts.otherGames().passes() > 0
                && facts.otherGames().catchableShare() <= typical - CLEARLY_BELOW
                ? "It's been like this all year. Only %s of his targets have been catchable, and "
                        .formatted(his) + compared
                : "It isn't always like that. This season %s of his targets have been catchable, "
                        .formatted(his) + "and " + compared;
    }

    private static Optional<String> afterTheCatch(Facts facts) {
        return facts.week().filter(week -> week.rated() > 0
                        && Math.abs(week.yardsOverExpected() / week.rated()) >= WORTH_SAYING)
                .map(week -> {
                    double average = week.yardsOverExpected() / week.rated();
                    return "He gained %.1f %s yards after each catch than expected.".formatted(
                            Math.abs(average), average < 0 ? "fewer" : "more");
                });
    }

    private static Optional<String> share(Facts facts, Cause cause) {
        Role role = facts.role();
        String of = facts.asked().position() == Position.RB ? "the team's carries and passes"
                : "the passes";
        if (role.trend() == Trend.SHRINKING) {
            return Optional.of("He was getting %s of %s before, and it's %s over his last %d games."
                    .formatted(percent(role.shareBefore().orElseThrow()), of,
                            percent(role.shareLately().orElseThrow()), Role.RECENT_GAMES));
        }
        boolean aboutWork = switch (cause) {
            case GOOD_WEEK, BETTER_THAN_USUAL, QUIET, BARELY_PLAYED, NOT_CHARTED,
                    NOTHING_STANDS_OUT -> true;
            case PASSES, DROPS, DROPS_AND_PASSES, HIS_THROWS, RECEIVERS_DROPPED -> false;
        };
        OptionalDouble that = Role.share(facts.game(), facts.asked().position());
        return !aboutWork || that.isEmpty() || role.usualShare().isEmpty() ? Optional.empty()
                : Optional.of("He got %s of %s that week, and he averages %s in his other games."
                        .formatted(percent(that.getAsDouble()), of,
                                percent(role.usualShare().getAsDouble())));
    }

    private static String work(Facts facts) {
        String targets = count(facts.stat("rec_tgt"), "target");
        return facts.asked().position() == Position.RB
                ? count(facts.stat("rush_att"), "carry") + " and " + targets : targets;
    }

    private static String count(int number, String what) {
        String plural = what.endsWith("ry") ? what.substring(0, what.length() - 1) + "ies"
                : what.endsWith("ss") ? what + "es" : what + "s";
        return number + " " + (number == 1 ? what : plural);
    }

    private static String times(int number) {
        return switch (number) {
            case 1 -> "once";
            case 2 -> "twice";
            default -> number + " times";
        };
    }

    private static String percent(double share) {
        return "%.0f%%".formatted(100 * share);
    }
}
