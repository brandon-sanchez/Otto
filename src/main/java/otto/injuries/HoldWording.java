package otto.injuries;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import otto.advice.Prose;
import otto.format.TelegramHtml;
import otto.injuries.Sidelined.Return;
import otto.injuries.Sidelined.Timing;
import otto.research.ReturnTimeline.Cited;

/**
 * Writes whether a player who is out is worth his roster spot: the answer in
 * bold, when he may be back and what to do with him, each in its own paragraph.
 */
final class HoldWording {

    private static final String PARAGRAPH = "\n\n";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMMM d", Locale.US);
    private static final ZoneId EASTERN = ZoneId.of("America/New_York");

    private HoldWording() {
    }

    enum Owner {
        USER, NOBODY, ANOTHER_TEAM
    }

    /** What the league lets players do between seasons. */
    enum Carryover {
        NONE, SOME, ALL
    }

    /** Where he sits, or could go, on the user's roster. */
    enum Spot {
        ON_IR, ON_TAXI, IR_OPEN, NO_IR, LOCKED
    }

    enum SeasonLeft {
        MORE_WEEKS, THIS_WEEK, NOTHING
    }

    /** What the user's roster and season allow. */
    record Situation(Owner owner, Carryover carryover, Spot spot, boolean rosterFull,
            SeasonLeft seasonLeft) {
    }

    private enum Call {

        HOLD("Hold on to %s.", true),
        HOLD_WITH_ROOM("Hold on to %s if you have the room.", true),
        HOLD_FOR_NEXT_YEAR("Hold on to %s for next year.", true),
        HOLD_ONLY_AS_A_KEEPER("Only hold on to %s if you'd keep him next year.", true),
        DROP("You can drop %s.", false),
        DROP_FOR_THE_IR_SPOT("You can drop %s if you need his IR spot.", false),
        DROP_FOR_THE_SPOT("You can drop %s if you need the spot.", false),
        STASH("Pick up %s and stash him.", true),
        STASH_WITH_ROOM("Pick up %s if you have a spot to spare.", true),
        STASH_FOR_NEXT_YEAR("Pick up %s for next year if you have a spot to spare.", true),
        LEAVE("Leave %s on waivers.", false),
        DONE_THIS_SEASON("Don't expect %s back this season.", false),
        STILL_OUT("%s is still out.", false);

        private final String headline;
        private final boolean wanted;

        Call(String headline, boolean wanted) {
            this.headline = headline;
            this.wanted = wanted;
        }
    }

    static InjuryNote write(Sidelined out, Situation user) {
        Call call = switch (user.owner()) {
            case USER -> held(out, user);
            case NOBODY -> stashed(out, user);
            case ANOTHER_TEAM -> out.noGamesLeft() ? Call.DONE_THIS_SEASON : Call.STILL_OUT;
        };
        String next = next(out, user, call);
        return new InjuryNote(out.playerId(), out.player(),
                TelegramHtml.bold(call.headline.formatted(TelegramHtml.escape(out.player()))),
                status(out, user.seasonLeft()) + tooLate(out, user.carryover())
                        + dropReason(out, user) + (next.isEmpty() ? "" : PARAGRAPH + next),
                why(out));
    }

    private static Call held(Sidelined out, Situation user) {
        Carryover carryover = user.carryover();
        boolean onIr = user.spot() == Spot.ON_IR;
        if (out.noGamesLeft()) {
            return switch (carryover) {
                case NONE -> Call.DROP;
                case SOME -> Call.HOLD_ONLY_AS_A_KEEPER;
                case ALL -> Call.HOLD_FOR_NEXT_YEAR;
            };
        }
        if (carryover == Carryover.ALL) {
            return Call.HOLD;
        }
        if (out.pointsPerGame().isPresent() && !out.worthTheWait()) {
            return onIr ? Call.DROP_FOR_THE_IR_SPOT : Call.DROP_FOR_THE_SPOT;
        }
        return onIr || out.worthTheWait() && out.timing() == Timing.IN_TIME ? Call.HOLD
                : Call.HOLD_WITH_ROOM;
    }

    private static Call stashed(Sidelined out, Situation user) {
        if (out.noGamesLeft()) {
            return user.carryover() == Carryover.ALL ? Call.STASH_FOR_NEXT_YEAR : Call.LEAVE;
        }
        if (!out.worthTheWait()) {
            return Call.LEAVE;
        }
        return user.spot() == Spot.IR_OPEN && out.timing() == Timing.IN_TIME ? Call.STASH
                : Call.STASH_WITH_ROOM;
    }

    private static String tooLate(Sidelined out, Carryover carryover) {
        return out.timing() == Timing.MAYBE_TOO_LATE && carryover != Carryover.ALL
                ? " He may not be back before your season ends." : "";
    }

    private static String dropReason(Sidelined out, Situation user) {
        return user.owner() != Owner.ANOTHER_TEAM && !out.noGamesLeft() && !out.worthTheWait()
                && out.pointsPerGame().isPresent() && user.carryover() != Carryover.ALL
                        ? " He wasn't scoring much before he got hurt." : "";
    }

    private static String next(Sidelined out, Situation user, Call call) {
        if (user.owner() == Owner.USER && user.spot() == Spot.LOCKED) {
            return "Sleeper won't let you move him until this week's games are over."
                    + (call.wanted ? workload(out) : "");
        }
        if (!call.wanted) {
            return "";
        }
        String where = user.owner() == Owner.USER ? kept(user.spot()) : added(user);
        return (where + workload(out)).strip();
    }

    private static String kept(Spot spot) {
        return switch (spot) {
            case ON_IR -> "He's already in your IR spot, so he isn't taking up a bench spot.";
            case ON_TAXI -> "He's on your taxi squad, so he isn't taking up a bench spot.";
            case IR_OPEN -> "I'd put him in your IR spot, so you can use his roster spot on "
                    + "someone else.";
            case NO_IR -> "You don't have an IR spot open for him, so he'll take up a bench spot.";
            case LOCKED -> "";
        };
    }

    private static String added(Situation user) {
        return (user.rosterFull() ? "You'll need to drop someone to make room. " : "")
                + (user.spot() == Spot.IR_OPEN ? "I'd put him in your IR spot once you have him."
                        : "").strip();
    }

    private static String workload(Sidelined out) {
        return out.noGamesLeft() ? ""
                : " He may not get his full workload in his first game back.";
    }

    private static String status(Sidelined out, SeasonLeft seasonLeft) {
        String injury = out.injury().map(each -> " with " + each).orElse("");
        String beforeYourSeasonEnds = out.noGamesLeft()
                ? ", so he won't be back before your season ends." : ".";
        String said = switch (out.expected()) {
            case Return.SeasonOver _ -> "He's out for the season%s.".formatted(injury);
            case Return.WeeksOut(int fewest, int most, Cited _) ->
                    "He's out%s, and the news says he'll miss %s%s".formatted(injury,
                            weeks(fewest, most), beforeYourSeasonEnds);
            case Return.WeeksOnReserve(int fewest, int most, Cited _, LocalDate _) ->
                    "He's on injured reserve%s and will probably miss %s%s".formatted(injury,
                            weeks(fewest, most), beforeYourSeasonEnds);
            case Return.DueBack(int week, Cited _) ->
                    "He's out%s, and the news says he's due back in week %d%s".formatted(injury,
                            week, beforeYourSeasonEnds);
            case Return.NoTimetable _ ->
                    "He's out%s, and the news says there's no timetable for his return."
                            .formatted(injury);
            case Return.Overdue _ -> ("He's out%s. The date the news gave for his return has "
                    + "passed, so I can't say when he'll be back.").formatted(injury);
            case Return.ReservedForTheYear _ ->
                    "He's on injured reserve%s and can't play again this regular season."
                            .formatted(injury);
            case Return.ReservedUntil(LocalDate _, int week) ->
                    "He's on injured reserve%s and can't play before week %d%s".formatted(injury,
                            week, beforeYourSeasonEnds);
            case Return.FreeToReturn(LocalDate _, int week) ->
                    ("He's on injured reserve%s. He's been allowed to come back since week %d, "
                            + "so I can't say when he will.").formatted(injury, week);
            case Return.Reserved _ -> ("He's on injured reserve%s, which keeps a player out for "
                    + "at least four games.").formatted(injury);
            case Return.Typical typical -> typical(typical, out);
            case Return.Unknown _ -> ("He's out%s. I don't have enough to go on to say how long "
                    + "he'll miss.").formatted(injury);
        };
        if (out.expected() instanceof Return.SeasonOver) {
            return said;
        }
        return switch (seasonLeft) {
            case MORE_WEEKS -> said;
            case THIS_WEEK -> "He's out%s, and this is the last week of your season."
                    .formatted(injury);
            case NOTHING -> "He's out%s, and your season is over.".formatted(injury);
        };
    }

    private static String typical(Return.Typical typical, Sidelined out) {
        String injury = out.injury().orElseThrow();
        String usually = "players who come back from one usually miss %s"
                .formatted(typical.absence().missed());
        return typical.longerThanUsual()
                ? "He's out with %s and has already missed %s. Most %s, so I can't say when he'll "
                        .formatted(injury, games(typical.missed()), usually) + "be back."
                : "He's out with %s, and %s.".formatted(injury, usually);
    }

    private static String why(Sidelined out) {
        String behind = switch (out.expected()) {
            case Return.SeasonOver(Cited source) -> quoted(source);
            case Return.WeeksOut(int _, int _, Cited source) -> quoted(source);
            case Return.WeeksOnReserve(int _, int _, Cited source, LocalDate since) ->
                    quoted(source) + "\n\n" + reserveRule(since);
            case Return.DueBack(int _, Cited source) -> quoted(source);
            case Return.NoTimetable(Cited source) -> quoted(source);
            case Return.Overdue(Cited source) -> quoted(source);
            case Return.ReservedForTheYear(LocalDate since) -> reserveRule(since);
            case Return.ReservedUntil(LocalDate since, int _) -> reserveRule(since);
            case Return.FreeToReturn(LocalDate since, int _) -> reserveRule(since);
            case Return.Reserved _ ->
                    "I don't know what day he went on injured reserve, so I can't say "
                            + "which week he could be back.";
            case Return.Typical typical -> ("Since 2023, %s fantasy regulars ruled out with %s "
                    + "came back that season.").formatted(typical.absence().cameBack(),
                            out.injury().orElseThrow());
            case Return.Unknown _ -> "No report I've read gives a date for his return, and I don't "
                    + "have enough similar cases to compare him with.";
        };
        return out.pointsPerGame().isEmpty() || out.worthTheWait() ? behind
                : behind + PARAGRAPH + String.format(Locale.US,
                        "He's averaged %.1f points a game this season in full PPR.",
                        out.pointsPerGame().getAsDouble());
    }

    private static String reserveRule(LocalDate since) {
        return "He went on injured reserve on %s, and players on it have to miss at least four "
                .formatted(DAY.format(since)) + "games.";
    }

    private static String quoted(Cited source) {
        return "The report from %s says: \"%s\"".formatted(day(source.published()),
                TelegramHtml.escape(source.statement()));
    }

    private static String day(Instant published) {
        return DAY.format(published.atZone(EASTERN));
    }

    private static String weeks(int fewest, int most) {
        return fewest == most ? "about %s more %s".formatted(Prose.count(most),
                most == 1 ? "week" : "weeks")
                : "%s to %s more weeks".formatted(Prose.count(fewest), Prose.count(most));
    }

    private static String games(int count) {
        return Prose.count(count) + (count == 1 ? " game" : " games");
    }
}
