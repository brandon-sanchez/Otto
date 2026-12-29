package otto.matchup;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Writes a {@link RouteEstimates.Estimate} as evidence facts, each labelled as an estimate. */
public final class RouteWords {

    private RouteWords() {
    }

    /** Returns the facts of one estimate, or one "unknown" fact with its reason. */
    public static Map<String, String> facts(RouteEstimates.Estimate estimate) {
        return switch (estimate) {
            case RouteEstimates.Estimate.Hidden hidden ->
                    Map.of("estimatedRoutes", "unknown: " + hidden.reason());
            case RouteEstimates.Estimate.Shown shown -> facts(shown);
        };
    }

    /** Returns an average game's routes in words, such as "about 31 a game (estimated)". */
    public static String perGame(RouteEstimates.Estimate.Shown shown) {
        return "about %s a game (estimated)".formatted(span(shown.perGame(), 0));
    }

    private static Map<String, String> facts(RouteEstimates.Estimate.Shown shown) {
        Map<String, String> facts = new LinkedHashMap<>();
        if (shown.targetsPerRoute() == null) {
            facts.put("routes", "about %s (estimated)".formatted(span(shown.perGame(), 0)));
            facts.put("perRouteRates", "unknown: one game has too few routes for a rate");
        } else {
            facts.put("routes", perGame(shown));
            facts.put("targetsPerRoute", "about %s (estimated)".formatted(
                    span(shown.targetsPerRoute(), 2)));
            facts.put("yardsPerRoute", "about %s (estimated)".formatted(
                    span(shown.yardsPerRoute(), 1)));
        }
        facts.put("howEstimated", "counts every pass play he was on the field for, so if he "
                + "stayed in to block his true routes are fewer and his rates higher");
        facts.put("sample", RankWords.count(shown.weeks().size(), "games"));
        return facts;
    }

    private static String span(RouteEstimates.Span span, int places) {
        String low = decimal(span.low(), places);
        String high = decimal(span.high(), places);
        return low.equals(high) ? low : low + " to " + high;
    }

    private static String decimal(double value, int places) {
        return String.format(Locale.ROOT, "%." + places + "f", value);
    }
}
