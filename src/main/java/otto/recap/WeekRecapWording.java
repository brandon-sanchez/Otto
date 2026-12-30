package otto.recap;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

import otto.format.TelegramHtml;
import otto.recap.WeekMatchup.Side;
import otto.recap.WeekMatchup.Started;
import otto.recap.WeekRecaps.Facts;
import otto.recap.WeekRecaps.Turned;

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
        List<String> message = facts.week().missingKickoffs().isEmpty() ? result(facts)
                : soFar(facts, now);
        return String.join(PARAGRAPH, message);
    }

    private static List<String> result(Facts facts) {
        WeekMatchup week = facts.week();
        List<String> message = new ArrayList<>();
        if (week.margin() == 0) {
            message.add(TelegramHtml.bold("You tied with %s.".formatted(opponent(week))));
            facts.yours().stream().findFirst().ifPresent(play -> message.add(
                    "Your biggest play was %s, which gave you %s points.".formatted(
                            PlayWording.owned(play), number(play.points()))));
        } else {
            message.add(TelegramHtml.bold("You %s by %s, and %s".formatted(
                    week.won() ? "won" : "lost", number(week.margin()), turned(facts))));
            message.add(because(facts));
            penalty(facts).ifPresent(message::add);
        }
        againstTheLeague(week).ifPresent(message::add);
        return message;
    }

    private static String turned(Facts facts) {
        return switch (facts.turned()) {
            case ONE_PLAY -> "one play did it.";
            case A_FEW_PLAYS -> "it wasn't just one play.";
            case NOT_PLAYS -> facts.week().won() ? "no single play would've changed that."
                    : "no single play would've saved you.";
        };
    }

    private static String because(Facts facts) {
        WeekMatchup week = facts.week();
        String them = week.won() ? "you" : opponent(week);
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
                ? "Your biggest play was %s. It gave you %s points, but you'd have won without it."
                        .formatted(PlayWording.owned(play), points)
                : "The play that hurt you most was %s. It gave %s %s points, but you'd have lost "
                        .formatted(PlayWording.owned(play), them, points) + "without it too.";
    }

    private static Optional<String> penalty(Facts facts) {
        boolean won = facts.week().won();
        return facts.wiped().stream().findFirst()
                .filter(wiped -> wiped.points() >= WORTH_MENTIONING)
                .map(wiped -> "You got %s too. %s %s%s, but a penalty took it back and cost %s about "
                        .formatted(won ? "lucky" : "unlucky",
                                TelegramHtml.escape(wiped.starter().name()),
                                wiped.passer() ? "threw a touchdown" : "scored",
                                won ? " for " + opponent(facts.week()) : "",
                                won ? "them" : "you")
                        + "%.0f.".formatted(wiped.points()));
    }

    private static Optional<String> againstTheLeague(WeekMatchup week) {
        int others = week.otherScores().size();
        if (others == 0) {
            return Optional.empty();
        }
        long beaten = week.wouldHaveBeaten();
        boolean goodScore = 2 * beaten >= others;
        String against = beaten == 0 ? "You'd have lost to every other team %s".formatted(week.label())
                : beaten == others ? "You'd have beaten every other team %s".formatted(week.label())
                        : "You'd %shave beaten %d of the other %d teams %s".formatted(
                                goodScore ? "" : "only ", beaten, others, week.label());
        if (week.won()) {
            return Optional.of(goodScore ? "It was a good score too. " + against + "."
                    : "I wouldn't read too much into it though. " + against + ".");
        }
        return Optional.of(goodScore ? "I wouldn't change anything though. " + against + "."
                : "It was a low score though. " + against
                        + ", so I'd look at who you're starting.");
    }

    private static List<String> soFar(Facts facts, Instant now) {
        WeekMatchup week = facts.week();
        List<String> message = new ArrayList<>(List.of(
                TelegramHtml.bold("I'm still missing %s.".formatted(games(week)))));
        facts.best().stream().findFirst().map(play -> week.won()
                ? "So far your biggest play was %s, which gave you %s points.".formatted(
                        PlayWording.owned(play), number(play.points()))
                : "So far the play that hurt you most was %s, which gave %s %s points.".formatted(
                        PlayWording.owned(play), opponent(week), number(play.points())))
                .ifPresent(message::add);
        message.add(whenToAsk(week.missingKickoffs().getLast(), now));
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
        boolean others = Stream.of(facts.week().user(), facts.week().opponent())
                .flatMap(side -> side.lineup().stream())
                .anyMatch(started -> started.starter().gsisId() == null && started.points() != 0);
        if (others) {
            left.add("Kickers and defenses aren't in there, because I only see plays with the ball.");
        }
        facts.unexplained().stream()
                .reduce((first, second) -> Math.abs(second.points()) > Math.abs(first.points())
                        ? second : first)
                .ifPresent(most -> left.add(("The plays don't quite add up to what %s scored. "
                        + "They're off by %s, which could be a bonus or a stat correction.")
                        .formatted(TelegramHtml.escape(most.player()),
                                number(Math.abs(most.points())))));
        return left.isEmpty() ? Optional.empty() : Optional.of(String.join(" ", left));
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
