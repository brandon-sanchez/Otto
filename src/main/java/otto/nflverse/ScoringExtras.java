package otto.nflverse;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import otto.nflverse.PlayByPlay.Extra;
import otto.nflverse.PlayByPlay.ExtraKind;

import static otto.nflverse.FeedRows.blankOrNa;
import static otto.nflverse.FeedRows.optionalNumber;

/**
 * Reads the fantasy points one play holds outside its catch or carry: turnovers,
 * two-point tries, laterals, and touchdowns on returns and recovered fumbles.
 */
final class ScoringExtras {

    static final Set<String> COLUMNS = Set.of("play_type", "posteam", "defteam",
            "two_point_attempt", "two_point_conv_result", "interception", "fumble_lost",
            "fumbled_1_player_id", "fumbled_1_team", "fumbled_2_player_id", "fumbled_2_team",
            "fumble_recovery_1_team", "fumble_recovery_2_team", "lateral_receiver_player_id", "lateral_receiving_yards",
            "lateral_rusher_player_id", "lateral_rushing_yards", "td_player_id", "td_team",
            "pass_touchdown", "rush_touchdown", "kickoff_returner_player_id",
            "punt_returner_player_id", "qtr", "wp", "def_wp", "half_seconds_remaining");

    private ScoringExtras() {
    }

    static List<Extra> of(Csv.Row row) {
        if ("no_play".equals(row.text("play_type"))) {
            return List.of();
        }
        List<Extra> extras = new ArrayList<>();
        if (yes(row, "two_point_attempt")) {
            if ("success".equals(row.text("two_point_conv_result"))) {
                add(extras, row, ExtraKind.TWO_POINT_PASS, "passer_player_id", null);
                add(extras, row, ExtraKind.TWO_POINT_CATCH, "receiver_player_id", null);
                add(extras, row, ExtraKind.TWO_POINT_RUN, "rusher_player_id", null);
            }
            return extras;
        }
        if (yes(row, "interception")) {
            add(extras, row, ExtraKind.INTERCEPTION, "passer_player_id", null);
        }
        add(extras, row, ExtraKind.LATERAL_CATCH, "lateral_receiver_player_id",
                "lateral_receiving_yards");
        add(extras, row, ExtraKind.LATERAL_RUN, "lateral_rusher_player_id",
                "lateral_rushing_yards");
        lostFumble(row, extras);
        otherTouchdown(row, extras);
        return extras;
    }

    /**
     * Keeps the fumble the other team got. Nobody recovers one that rolls out of the
     * end zone, and the other team gets the ball there too.
     */
    private static void lostFumble(Csv.Row row, List<Extra> extras) {
        if (!yes(row, "fumble_lost")) {
            return;
        }
        Stream.of("1", "2")
                .filter(nth -> !blankOrNa(row.text("fumbled_%s_player_id".formatted(nth)))
                        && !row.text("fumble_recovery_%s_team".formatted(nth))
                                .equals(row.text("fumbled_%s_team".formatted(nth))))
                .findFirst()
                .ifPresent(nth -> extras.add(extra(row, ExtraKind.LOST_FUMBLE,
                        row.text("fumbled_%s_player_id".formatted(nth)),
                        row.text("fumbled_%s_team".formatted(nth)), null, null)));
    }

    private static void otherTouchdown(Csv.Row row, List<Extra> extras) {
        String scorer = row.text("td_player_id");
        if (blankOrNa(scorer) || yes(row, "pass_touchdown") || yes(row, "rush_touchdown")) {
            return;
        }
        boolean returned = scorer.equals(row.text("kickoff_returner_player_id"))
                || scorer.equals(row.text("punt_returner_player_id"));
        if (returned || row.text("td_team").equals(row.text("posteam"))) {
            extras.add(extra(row, returned ? ExtraKind.RETURN_TOUCHDOWN
                    : ExtraKind.RECOVERY_TOUCHDOWN, scorer, row.text("td_team"), null, null));
        }
    }

    private static void add(List<Extra> extras, Csv.Row row, ExtraKind kind, String player,
            String yards) {
        String gsisId = row.text(player);
        if (!blankOrNa(gsisId)) {
            extras.add(extra(row, kind, gsisId, row.text("posteam"),
                    yards == null ? null : PlayByPlayFeed.optionalInteger(row, yards),
                    yards != null && gsisId.equals(row.text("td_player_id")) ? true : null));
        }
    }

    private static Extra extra(Csv.Row row, ExtraKind kind, String gsisId, String team,
            Integer yards, Boolean touchdown) {
        return new Extra(row.text("game_id"), row.text("play_id"), row.integer("week"),
                NflTeams.normalize(team), kind, gsisId, yards, touchdown,
                PlayByPlayFeed.optionalInteger(row, "qtr"),
                PlayByPlayFeed.optionalInteger(row, "half_seconds_remaining"),
                PlayByPlayFeed.roundedWinProbability(row,
                        team.equals(row.text("defteam")) ? "def_wp" : "wp"));
    }

    private static boolean yes(Csv.Row row, String column) {
        Double value = optionalNumber(row, column);
        return value != null && value == 1;
    }
}
