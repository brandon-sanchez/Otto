package otto.matchup;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;

import otto.nflverse.Schedule;

/** Words for a game's betting line, shared by the evidence and the chat. */
public final class BettingLine {

    private BettingLine() {
    }

    /** Returns points without a trailing zero, such as "28.75" or "7". */
    public static String points(double points) {
        return new DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.ROOT))
                .format(points);
    }

    /** Returns the line seen from one side, holding only the numbers that are posted. */
    static Map<String, String> facts(Schedule.Game game, String team) {
        Map<String, String> facts = new LinkedHashMap<>();
        implied(game, team, "impliedTeamTotal", facts);
        implied(game, game.opponent(team), "opponentImpliedTotal", facts);
        game.favoredBy(team).ifPresent(by -> facts.put("spread", spread(team, by)));
        if (game.line().total() != null) {
            facts.put("gameTotal", points(game.line().total()) + " points");
        }
        return facts;
    }

    private static void implied(Schedule.Game game, String team, String name,
            Map<String, String> facts) {
        OptionalDouble implied = game.impliedTotal(team);
        implied.ifPresent(points -> facts.put(name, "the %s are implied for %s points"
                .formatted(TeamNames.nickname(team), points(points))));
    }

    private static String spread(String team, double favoredBy) {
        String name = TeamNames.nickname(team);
        if (favoredBy == 0) {
            return "neither team is favored";
        }
        return favoredBy > 0
                ? "the %s are favored by %s points".formatted(name, points(favoredBy))
                : "the %s are underdogs by %s points".formatted(name, points(-favoredBy));
    }
}
