package otto.injuries;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.Optional;

import otto.advice.BundlePlayer;
import otto.format.TelegramHtml;
import otto.injuries.Doubt.Chance;
import otto.nflverse.InjuryReports.Practice;

/**
 * Writes what to do about a hurt player: the action in bold as a
 * headline of its own, so a user in a hurry can read only that, then one plain
 * reason and the next step. Numbers stay in the "why?", which adds to those and
 * never says them again.
 */
final class InjuryWording {

    private static final String PARAGRAPH = "\n\n";
    private static final ZoneId EASTERN = ZoneId.of("America/New_York");
    private static final int NIGHT = 19;

    private InjuryWording() {
    }

    record Cover(Instant kickoff, Optional<Backup> backup, boolean rosterFull,
            boolean benchStillOpen) {
    }

    /** How a reason opens: "He's" right under the headline, or his name when it stands apart. */
    enum Subject {
        PRONOUN, NAME
    }

    static InjuryNote start(Doubt doubt, Optional<Cover> cover, Subject subject) {
        boolean late = cover.filter(known -> late(known.kickoff())).isPresent();
        String player = TelegramHtml.escape(doubt.player());
        String action = switch (doubt.chance()) {
            case Chance.Known(PlayOdds odds) -> switch (odds.verdict()) {
                case ALMOST_CERTAIN -> "Start %s like normal.";
                case LIKELY -> late ? "Start %s, but have a backup ready."
                        : "Start %s, but check that he's active.";
                case UNSURE -> "Have someone ready for %s.";
            };
            case Chance.NoFinalReport _, Chance.TooLittleToGoOn _ -> "Keep an eye on %s.";
        };
        String when = late ? " and doesn't play until " + day(cover.get().kickoff(), true) : "";
        String next = doubt.almostCertain() ? ""
                : cover.map(known -> PARAGRAPH + plan(doubt, known)).orElse("");
        return new InjuryNote(doubt.playerId(), doubt.player(),
                TelegramHtml.bold(action.formatted(player)),
                (subject == Subject.NAME ? surname(doubt.player()) + " is" : "He's")
                        + " Questionable"
                        + doubt.injury().map(injury -> " with " + injury).orElse("") + when
                        + likelihood(doubt.chance(), !when.isEmpty()) + next,
                why(doubt));
    }

    private static String likelihood(Chance chance, boolean newSentence) {
        return switch (chance) {
            case Chance.Known(PlayOdds odds) -> switch (odds.verdict()) {
                case ALMOST_CERTAIN -> (newSentence ? ". He" : ", but he")
                        + " practiced in full, and players who do that almost always play.";
                case LIKELY -> (newSentence ? ". Players" : ", but players")
                        + " like him usually play, so I'd stick with him.";
                case UNSURE -> (newSentence ? ". He " : " and ")
                        + (odds.practice() == Practice.LIMITED
                                ? "was limited in practice, so it could go either way."
                                : "didn't practice, so it's close to a coin flip.");
            };
            case Chance.NoFinalReport _ -> ". I haven't seen his team's final injury report yet, "
                    + "so I can't say how likely he is to play.";
            case Chance.TooLittleToGoOn _ -> ". I don't have enough to go on to say how likely "
                    + "he is to play.";
        };
    }

    private static String plan(Doubt doubt, Cover cover) {
        String player = surname(doubt.player());
        if (cover.backup().isEmpty() && !cover.benchStillOpen()) {
            return "Nobody on your bench can still replace him, so I'd leave him in.";
        }
        if (cover.backup().isEmpty()) {
            return late(cover.kickoff())
                    ? "Nobody I'd use plays that late, so you'd have to decide before the earlier "
                            + "games start whether to risk it."
                    : "Nobody I'd use could still replace him at kickoff, so check on him "
                            + "before then.";
        }
        Backup backup = cover.backup().get();
        String name = TelegramHtml.escape(backup.player());
        if (!backup.pickup() && backup.shift().isEmpty()) {
            return late(cover.kickoff())
                    ? "If he's ruled out, you can still swap in %s, who %s.".formatted(name,
                            plays(backup, cover))
                    : "If he's active on %s, I'd still start him. If he's not, I'd go with %s."
                            .formatted(day(cover.kickoff(), false), name);
        }
        String shifted = backup.shift().map(shift -> "put him in your %s spot%s move %s to %s"
                .formatted(shift.to().label(), backup.pickup() ? "," : " and",
                        TelegramHtml.escape(shift.mover()), shift.from().label())).orElse("");
        String added = backup.pickup() ? "%spick up %s, who %s".formatted(
                shifted.isEmpty() ? "" : ", and ", name, plays(backup, cover)) : "";
        return "I'd %s%s. If %s is ruled out, you can still swap %s in%s.".formatted(shifted, added,
                player, backup.pickup() ? surname(backup.player()) : name,
                backup.pickup() ? "" : ", because he " + plays(backup, cover))
                + (backup.pickup() && cover.rosterFull()
                        ? " You'll need to drop someone to make room." : "");
    }

    private static String plays(Backup backup, Cover cover) {
        String his = day(backup.kickoff(), false);
        if (backup.kickoff().equals(cover.kickoff())) {
            return late(cover.kickoff()) ? "also plays " + his : "plays at the same time";
        }
        if (backup.kickoff().isBefore(cover.kickoff())) {
            return "plays just before him";
        }
        return his.equals(day(cover.kickoff(), false)) ? "plays later that day" : "plays " + his;
    }

    /** Writes whether a Questionable player the user doesn't start is likely to play. */
    static InjuryNote willHePlay(Doubt doubt) {
        String headline = switch (doubt.chance()) {
            case Chance.Known(PlayOdds odds) -> switch (odds.verdict()) {
                case ALMOST_CERTAIN -> "%s should play.";
                case LIKELY -> "%s will probably play.";
                case UNSURE -> "%s could go either way.";
            };
            case Chance.NoFinalReport _, Chance.TooLittleToGoOn _ ->
                    "I can't say yet if %s will play.";
        };
        String likelihood = switch (doubt.chance()) {
            case Chance.Known(PlayOdds odds) -> switch (odds.verdict()) {
                case ALMOST_CERTAIN -> likelihood(doubt.chance(), false);
                case LIKELY -> ", but players like him usually do.";
                case UNSURE -> odds.practice() == Practice.LIMITED
                        ? " and was limited in practice."
                        : " and didn't practice, so it's close to a coin flip.";
            };
            case Chance.NoFinalReport _ -> ", and I haven't seen his team's final injury "
                    + "report yet.";
            case Chance.TooLittleToGoOn _ -> ", and I don't have enough to go on.";
        };
        return new InjuryNote(doubt.playerId(), doubt.player(),
                TelegramHtml.bold(headline.formatted(TelegramHtml.escape(doubt.player()))),
                "He's Questionable"
                        + doubt.injury().map(injury -> " with " + injury).orElse("") + likelihood,
                why(doubt));
    }

    static InjuryNote alreadyKickedOff(String playerId, String player) {
        return new InjuryNote(playerId, player, TelegramHtml.bold(
                "It's too late to change %s this week.".formatted(TelegramHtml.escape(player))),
                "His game has already started.",
                "Sleeper locks a player when his game kicks off.");
    }

    static InjuryNote doubtful(String playerId, String player, Optional<String> injury) {
        return new InjuryNote(playerId, player, TelegramHtml.bold("Don't count on %s this week."
                .formatted(TelegramHtml.escape(player))), "He's Doubtful"
                + injury.map(each -> " with " + each).orElse("")
                + ", and players listed that way almost never play.",
                "Since 2023, only 1 of 179 fantasy players listed as Doubtful has played.");
    }

    /**
     * Writes the doubt about the player Otto picks over another one.
     *
     * @param otherCanWait whether the other player can still start once the doubt is settled
     */
    static String pickedOver(Doubt doubt, String other, boolean otherCanWait) {
        String player = surname(doubt.player());
        String sentence = player + " is Questionable"
                + doubt.injury().map(injury -> " with " + injury).orElse("")
                + likelihood(doubt.chance(), false);
        if (doubt.almostCertain()) {
            return sentence;
        }
        return sentence + PARAGRAPH + (otherCanWait
                ? "If he's ruled out, go with %s.".formatted(surname(other))
                : "%s plays first, so you may have to choose before you know if %s is active."
                        .formatted(surname(other), player));
    }

    static String why(Doubt doubt) {
        return switch (doubt.chance()) {
            case Chance.Known(PlayOdds odds) -> {
                String who = odds.regular() ? "good fantasy players"
                        : "players averaging under %.0f points".formatted(PlayOdds.REGULAR_POINTS);
                String sentence = switch (odds.practice()) {
                    case FULL -> "Since 2023, %s who practiced in full have played %s.";
                    case LIMITED -> (odds.verdict() == PlayOdds.Verdict.UNSURE ? ""
                            : "He got in a limited practice. ")
                            + "Since 2023, %s in that spot have played %s.";
                    case DID_NOT_PRACTICE -> "Since 2023, %s who didn't practice have played %s.";
                };
                yield sentence.formatted(who, odds.howOften());
            }
            case Chance.NoFinalReport _ -> "How much he practices late in the week says the most, "
                    + "so ask me again once that report is out.";
            case Chance.TooLittleToGoOn _ -> "I compare players by how much they practiced and "
                    + "how much they've scored this season, and I'm missing one of those for him.";
        };
    }

    /** Whether a game starts after nearly everyone else's: Sunday night or later. */
    static boolean late(Instant kickoff) {
        ZonedDateTime local = kickoff.atZone(EASTERN);
        return local.getDayOfWeek() == DayOfWeek.MONDAY || local.getDayOfWeek() == DayOfWeek.TUESDAY
                || local.getDayOfWeek() == DayOfWeek.SUNDAY && local.getHour() >= NIGHT;
    }

    private static String day(Instant kickoff, boolean timeOfDay) {
        ZonedDateTime local = kickoff.atZone(EASTERN);
        return local.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.US)
                + (timeOfDay && local.getHour() >= NIGHT ? " night" : "");
    }

    private static String surname(String fullName) {
        return TelegramHtml.escape(BundlePlayer.surname(fullName));
    }
}
