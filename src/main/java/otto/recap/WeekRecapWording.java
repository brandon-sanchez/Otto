package otto.recap;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

import otto.format.Sentence;
import otto.format.TelegramHtml;
import otto.recap.FantasyStarter.Unit;
import otto.recap.WeekMatchup.Length;
import otto.recap.WeekMatchup.Side;
import otto.recap.WeekMatchup.Started;
import otto.recap.WeekRecaps.Facts;
import otto.recap.WeekRecaps.Turned;
import otto.recap.WeekRecaps.Unexplained;

/**
 * Writes a week's recap: the result in bold, the play or player behind it, any
 * touchdown a penalty took back, then how the score held up against the league.
 */
final class WeekRecapWording {

    private static final String PARAGRAPH = "\n\n";
    private static final ZoneId EASTERN = ZoneId.of("America/New_York");
    private static final int EVENING = 19;
    private static final double WORTH_MENTIONING = 3;
    private static final Duration PLAYS_ARRIVE_WITHIN = Duration.ofDays(2);

    private WeekRecapWording() {
    }

    static String message(Facts facts, Instant now) {
        WeekMatchup week = facts.week();
        List<String> message = !week.missingKickoffs().isEmpty() ? soFar(facts, now)
                : week.length() == Length.FIRST_OF_TWO ? halfway(facts) : result(facts);
        return String.join(PARAGRAPH, message);
    }

    private static List<String> result(Facts facts) {
        WeekMatchup week = facts.week();
        String twoWeeks = week.length() == Length.BOTH_WEEKS ? " over two weeks" : "";
        List<String> message = new ArrayList<>();
        if (week.margin() == 0) {
            message.add(TelegramHtml.bold(Sentence.end("You tied with %s%s".formatted(
                    week.opponent().name(), twoWeeks))));
            facts.yours().stream().findFirst().ifPresent(play -> message.add(
                    "Your biggest play was %s, which gave you %s points.".formatted(
                            PlayWording.owned(play), number(play.points()))));
        } else {
            message.add(TelegramHtml.bold("You %s by %s%s%s".formatted(
                    week.won() ? "won" : "lost", number(week.margin()), twoWeeks,
                    turned(facts))));
            message.add(because(facts));
            penalty(facts).ifPresent(message::add);
        }
        againstTheLeague(week).ifPresent(message::add);
        return message;
    }

    private static String turned(Facts facts) {
        return switch (facts.turned()) {
            case ONE_PLAY -> ", and one play did it.";
            case A_FEW_PLAYS -> ", and it wasn't just one play.";
            case NOT_PLAYS -> facts.week().won() ? ", and no single play would've changed that."
                    : ", and no single play would've saved you.";
            case COMMISSIONER -> " because your commissioner changed a score.";
        };
    }

    private static String because(Facts facts) {
        WeekMatchup week = facts.week();
        String them = week.won() ? "you" : opponent(week);
        if (facts.turned() == Turned.COMMISSIONER) {
            return "Your players scored %s and %s scored %s.".formatted(
                    number(week.user().played()), PlayWording.possessive(opponent(week)),
                    number(week.opponent().played()));
        }
        if (facts.turned() == Turned.NOT_PLAYS) {
            Side winner = week.won() ? week.user() : week.opponent();
            Started best = winner.lineup().stream()
                    .reduce((first, second) -> second.points() > first.points() ? second : first)
                    .orElseThrow();
            return "%s did the most for %s with %s points.".formatted(
                    TelegramHtml.escape(best.starter().name()), them, number(best.points()));
        }
        ScoringPlay play = facts.best().getFirst();
        String points = number(play.points());
        if (facts.turned() == Turned.ONE_PLAY) {
            return "%s, and that gave %s %s points.".formatted(PlayWording.sentence(play), them,
                    points);
        }
        return week.won()
                ? "%s It gave you %s points, but you'd have won without it.".formatted(
                        Sentence.end("Your biggest play was " + PlayWording.owned(play)), points)
                : "%s It gave %s %s points, but you'd have lost without it too.".formatted(
                        Sentence.end("The play that hurt you most was " + PlayWording.owned(play)),
                        them, points);
    }

    private static Optional<String> penalty(Facts facts) {
        boolean won = facts.week().won();
        return facts.wiped().stream().findFirst()
                .filter(wiped -> wiped.points() >= WORTH_MENTIONING
                        && facts.turned() != Turned.COMMISSIONER)
                .map(wiped -> "You got %s too. %s %s%s, but a penalty took it back and cost %s about "
                        .formatted(won ? "lucky" : "unlucky",
                                TelegramHtml.escape(wiped.starter().name()),
                                wiped.passer() ? "threw a touchdown" : "scored",
                                won ? " for " + opponent(facts.week()) : "",
                                won ? "them" : "you")
                        + "%.0f.".formatted(wiped.points()));
    }

    private static Optional<String> againstTheLeague(WeekMatchup week) {
        if (week.otherScores().isEmpty()) {
            return Optional.empty();
        }
        String against = "You'd " + scoreAgainstOthers(week);
        if (week.won()) {
            return Optional.of(week.goodScore() ? "It was a good score too. " + against + "."
                    : "I wouldn't read too much into it though. " + against + ".");
        }
        return Optional.of(week.goodScore() ? "I wouldn't change anything though. " + against + "."
                : "It was a low score though. " + against
                        + ", so I'd look at who you're starting.");
    }

    private static String scoreAgainstOthers(WeekMatchup week) {
        int others = week.otherScores().size();
        long beaten = week.wouldHaveBeaten();
        return beaten == 0 ? "have lost to every other team " + week.when()
                : beaten == others ? "have beaten every other team " + week.when()
                        : "%shave beaten %d of the other %d teams %s".formatted(
                                week.goodScore() ? "" : "only ", beaten, others, week.when());
    }

    static String worstBeat(Facts facts) {
        WeekMatchup week = facts.week();
        String loss = "You lost to %s by %s".formatted(opponent(week), number(week.margin()));
        boolean both = week.length() == Length.BOTH_WEEKS;
        String name = both ? "%d and %d".formatted(week.week() - 1, week.week())
                : String.valueOf(week.week());
        return String.join(PARAGRAPH, week.goodScore() ? List.of(
                TelegramHtml.bold(both ? "Weeks %s were your worst beat.".formatted(name)
                        : "Week %s was your worst beat.".formatted(name)),
                "%s, but you'd %s.".formatted(loss, scoreAgainstOthers(week)), because(facts))
                : List.of(TelegramHtml.bold("You haven't had a bad beat this year."),
                        "The closest you came was %s %s. %s, and you'd %s.".formatted(
                                both ? "weeks" : "week", name, loss,
                                scoreAgainstOthers(week))));
    }

    static Explanation unbeaten() {
        return new Explanation(TelegramHtml.bold("You haven't lost this year."),
                "There's no loss to look into yet.");
    }

    private static List<String> soFar(Facts facts, Instant now) {
        WeekMatchup week = facts.week();
        List<String> message = new ArrayList<>(List.of(
                TelegramHtml.bold("I'm still missing %s.".formatted(games(week)))));
        biggestSoFar(facts).ifPresent(message::add);
        message.add(whenToAsk(week.missingKickoffs().getLast(), now));
        return message;
    }

    private static Optional<String> biggestSoFar(Facts facts) {
        WeekMatchup week = facts.week();
        return facts.best().stream().findFirst().map(play -> week.won()
                ? "So far your biggest play was %s, which gave you %s points.".formatted(
                        PlayWording.owned(play), number(play.points()))
                : "So far the play that hurt you most was %s, which gave %s %s points.".formatted(
                        PlayWording.owned(play), opponent(week), number(play.points())));
    }

    private static List<String> halfway(Facts facts) {
        WeekMatchup week = facts.week();
        String standing = week.margin() == 0 ? "tied with"
                : number(week.margin()) + (week.won() ? " ahead of" : " behind");
        List<String> message = new ArrayList<>(List.of(TelegramHtml.bold(
                "You're %s %s after the first of two weeks.".formatted(standing,
                        week.opponent().name()))));
        biggestSoFar(facts).ifPresent(message::add);
        message.add("Both weeks count in this round, so ask me again when the second one's over.");
        return message;
    }

    private static String games(WeekMatchup week) {
        List<Instant> kickoffs = week.missingKickoffs();
        if (kickoffs.size() > 1) {
            List<String> names = kickoffs.stream().map(WeekRecapWording::day).distinct().toList();
            return names.size() == kickoffs.size() && names.size() == 2
                    ? "%s's and %s's games".formatted(names.getFirst(), names.getLast())
                    : kickoffs.size() + " games";
        }
        return day(kickoffs.getFirst()) + "'s game";
    }

    private static String day(Instant kickoff) {
        ZonedDateTime local = kickoff.atZone(EASTERN);
        return weekday(local.toLocalDate()) + (local.getHour() >= EVENING ? " night" : "");
    }

    private static String weekday(LocalDate date) {
        return date.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.US);
    }

    private static String whenToAsk(Instant lastKickoff, Instant now) {
        if (now.isAfter(lastKickoff.plus(PLAYS_ARRIVE_WITHIN))) {
            return "That should've been in by now, so I can't tell you when I'll have the rest.";
        }
        LocalDate ready = lastKickoff.atZone(EASTERN).toLocalDate().plusDays(1);
        LocalDate tomorrow = now.atZone(EASTERN).toLocalDate().plusDays(1);
        return "Ask me again %s and I'll have the rest.".formatted(
                ready.isAfter(tomorrow) ? "on " + weekday(ready) : "tomorrow");
    }

    static String plays(Facts facts) {
        List<ScoringPlay> yours = top(facts.yours());
        List<ScoringPlay> theirs = top(facts.theirs());
        List<String> message = new ArrayList<>();
        list("Your", yours).ifPresent(message::add);
        list(PlayWording.possessive(opponent(facts.week())), theirs).ifPresent(message::add);
        if (message.isEmpty()) {
            return "I don't have any plays from either lineup yet.";
        }
        decided(Stream.concat(yours.stream(), theirs.stream()).toList()).ifPresent(message::add);
        leftOut(facts).ifPresent(message::add);
        changedScores(facts).ifPresent(message::add);
        return String.join(PARAGRAPH, message);
    }

    private static List<ScoringPlay> top(List<ScoringPlay> plays) {
        return plays.stream().filter(play -> play.points() > 0).limit(WeekRecaps.TOP_PLAYS)
                .toList();
    }

    private static Optional<String> list(String whose, List<ScoringPlay> plays) {
        return plays.isEmpty() ? Optional.empty()
                : Optional.of("%s biggest plays:\n%s".formatted(whose, String.join("\n",
                        plays.stream().map(play -> PlayWording.line(play, plays)).toList())));
    }

    private static Optional<String> decided(List<ScoringPlay> listed) {
        List<String> late = listed.stream()
                .filter(play -> play.touchdown() && play.afterTheGameWasDecided())
                .map(play -> PlayWording.shortName(play, listed)).distinct().toList();
        return switch (late.size()) {
            case 0 -> Optional.empty();
            case 1 -> Optional.of(("%s scored after his game was already decided, so I wouldn't "
                    + "expect that every week.").formatted(late.getFirst()));
            default -> Optional.of(("%s and %s scored after their games were already decided, so I "
                    + "wouldn't expect that every week.").formatted(
                            String.join(", ", late.subList(0, late.size() - 1)), late.getLast()));
        };
    }

    private static Optional<String> leftOut(Facts facts) {
        List<String> left = new ArrayList<>();
        boolean kickers = leftOut(facts, Unit.KICKER_OR_TEAM_DEFENSE).findAny().isPresent();
        boolean defenders = leftOut(facts, Unit.DEFENDER).findAny().isPresent();
        if (kickers || defenders) {
            left.add("%s aren't in there, because I only see plays with the ball.".formatted(
                    !defenders ? "Kickers and defenses" : !kickers ? "Defensive players"
                            : "Kickers, defenses and defensive players"));
        }
        leftOut(facts, Unit.OFFENSE).max(Comparator.comparingDouble(
                        most -> Math.abs(most.points())))
                .ifPresent(most -> left.add(most.starter().gsisId() == null
                        ? Sentence.end("I couldn't find any plays for " + (most.starter()
                                .position() == null ? "one of the starters"
                                        : TelegramHtml.escape(most.starter().name())))
                        : ("The plays don't quite add up to what %s scored. They're off by %s, "
                                + "which could be a bonus or a stat correction.").formatted(
                                        TelegramHtml.escape(most.starter().name()),
                                        number(Math.abs(most.points())))));
        return left.isEmpty() ? Optional.empty() : Optional.of(String.join(" ", left));
    }

    private static Stream<Unexplained> leftOut(Facts facts, Unit unit) {
        return facts.unexplained().stream().filter(left -> left.starter().unit() == unit);
    }

    private static Optional<String> changedScores(Facts facts) {
        WeekMatchup week = facts.week();
        List<String> changed = new ArrayList<>();
        if (week.user().changedByCommissioner()) {
            changed.add(changedScore(facts, "your", "your", week.user()));
        }
        if (week.opponent().changedByCommissioner()) {
            changed.add(changedScore(facts, PlayWording.possessive(opponent(week)), "their",
                    week.opponent()));
        }
        return changed.isEmpty() ? Optional.empty() : Optional.of(String.join(" ", changed));
    }

    private static String changedScore(Facts facts, String whose, String their, Side side) {
        return "Your commissioner changed %s score to %s%s.".formatted(whose,
                number(side.points()), facts.turned() == Turned.COMMISSIONER ? ""
                        : ", and %s players scored %s".formatted(their, number(side.played())));
    }

    private static String opponent(WeekMatchup week) {
        return TelegramHtml.escape(week.opponent().name());
    }

    private static String number(double points) {
        String tenths = "%.1f".formatted(points);
        return "0.0".equals(tenths) ? "%.2f".formatted(points)
                : tenths.endsWith(".0") ? tenths.substring(0, tenths.length() - 2) : tenths;
    }
}
