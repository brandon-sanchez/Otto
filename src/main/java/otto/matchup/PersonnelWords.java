package otto.matchup;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import otto.matchup.PersonnelEstimates.Estimate;
import otto.matchup.PersonnelEstimates.Mix;
import otto.matchup.PersonnelEstimates.Restart;

/** Writes a {@link PersonnelEstimates.Estimate} as evidence facts, each labelled as an estimate. */
public final class PersonnelWords {

    /** The fact that says why there is no estimate. */
    public static final String UNKNOWN_FACT = "personnelGroupings";

    /**
     * How far each range reaches either way: nine in ten of the 2025 estimates
     * it is shown for were that close.
     */
    private static final double COMMON_GROUPING_ERROR = 0.10;
    private static final double TWO_BACK_ERROR = 0.11;
    private static final double TIGHT_END_HEAVY_ERROR = 0.13;

    private static final double WORTH_SAYING = 0.10;

    /** The two-tight-end rate past which the estimate can't tell two tight ends from three. */
    private static final double TIGHT_END_HEAVY = 0.40;

    private PersonnelWords() {
    }

    /** Returns the facts of one estimate, or one "unknown" fact with its reason. */
    public static Map<String, String> facts(Estimate estimate) {
        return switch (estimate) {
            case Estimate.Hidden hidden -> Map.of(UNKNOWN_FACT, "unknown: " + hidden.reason());
            case Estimate.Shown shown -> facts(shown);
        };
    }

    private static Map<String, String> facts(Estimate.Shown shown) {
        Map<String, String> facts = new LinkedHashMap<>();
        Mix mix = shown.mix();
        facts.put("threeReceivers", eleven(mix));
        boolean tightEndHeavy = mix.twoTightEnds() >= TIGHT_END_HEAVY;
        facts.put("twoTightEnds", tightEndHeavy
                ? "unknown: his team uses so many tight ends that Otto can't tell plays with two "
                        + "from plays with three"
                : "12 personnel (one back, two tight ends) on about %s of plays (estimated)"
                        .formatted(range(mix.twelve(), COMMON_GROUPING_ERROR)));
        facts.put("twoOrMoreTightEnds", "two or three tight ends on about %s of plays; "
                .formatted(tightEndHeavy ? range(mix.twoTightEnds(), TIGHT_END_HEAVY_ERROR)
                        : RankWords.percent(mix.twoTightEnds()))
                + "the league average is about %s (estimated)"
                        .formatted(RankWords.percent(shown.leagueTwoTightEnds())));
        if (mix.twentyOne() >= WORTH_SAYING) {
            facts.put("twoBacks", "21 personnel (two backs, one tight end) on about %s of "
                    .formatted(range(mix.twentyOne(), TWO_BACK_ERROR)) + "plays (estimated)");
        }
        if (mix.extraLineman() >= WORTH_SAYING) {
            facts.put("extraLineman", "a sixth lineman on about %s of plays (estimated)"
                    .formatted(RankWords.percent(mix.extraLineman())));
        }
        facts.put("hisPart", hisPart(shown));
        facts.put("weeksCounted", weeks(shown.weeks()) + ", recent games counting most");
        shown.restart().ifPresent(restart -> facts.put("startedOver", startedOver(restart)));
        return facts;
    }

    private static String eleven(Mix mix) {
        return "11 personnel (one back, one tight end, three receivers) on about %s of "
                .formatted(range(mix.eleven(), COMMON_GROUPING_ERROR)) + "plays (estimated)";
    }

    private static String hisPart(Estimate.Shown shown) {
        String reading = switch (shown.role()) {
            case STAYS_ON_FOR_TWO_TIGHT_ENDS -> "so he usually stays on the field for at least "
                    + "half of the plays in 12 personnel (estimated)";
            case COMES_OFF_FOR_TWO_TIGHT_ENDS -> "so he is usually off the field for at least "
                    + "half of the plays in 12 personnel (estimated)";
            case PLAYS_WITH_ONE_OR_TWO_TIGHT_ENDS -> "so he is usually on the field for at least "
                    + "half of the plays whether his team uses one tight end or two (estimated)";
            case UNCLEAR -> null;
        };
        return reading == null
                ? "unknown: his snaps don't settle which groupings he stays on the field for"
                : "he plays about %s of snaps, ".formatted(RankWords.percent(shown.snapShare()))
                        + reading;
    }

    private static String startedOver(Restart restart) {
        return switch (restart) {
            case Restart.NewCoach coach -> "only games since %s's first as head coach, in week %d, "
                    .formatted(coach.name(), coach.week()) + "are counted";
            case Restart.Shift shift -> ("only games since a sharp change in the groupings are "
                    + "counted; in %s it was %s, with two or three tight ends on about %s "
                    + "(estimated). Changes this sharp have often faded").formatted(
                            weeks(shift.beforeWeeks()), eleven(shift.before()),
                            RankWords.percent(shift.before().twoTightEnds()));
        };
    }

    private static String weeks(List<Integer> weeks) {
        return "weeks %d to %d".formatted(weeks.getFirst(), weeks.getLast());
    }

    private static String range(double rate, double error) {
        return "%s to %s".formatted(RankWords.percent(Math.max(0, rate - error)),
                RankWords.percent(Math.min(1, rate + error)));
    }
}
