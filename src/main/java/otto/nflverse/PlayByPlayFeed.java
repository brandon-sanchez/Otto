package otto.nflverse;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static otto.nflverse.FeedRows.REGULAR_SEASON;
import static otto.nflverse.FeedRows.blankOrNa;
import static otto.nflverse.FeedRows.optionalNumber;
import static otto.nflverse.FeedRows.requireColumns;

final class PlayByPlayFeed implements FeedSpec<PlayByPlay.Row, PlayByPlay> {

    /**
     * Scrambles are runs and count as the quarterback's carry, as they do
     * in the weekly stats, and as his dropback. nflverse writes a sack as
     * a pass. Every other play type carries no opportunity.
     */
    private static final Set<String> PLAYS = Set.of("pass", "run");

    private static final Set<String> COLUMNS = Set.of(
            "game_id", "play_id", "week", "season_type", "posteam", "defteam", "play_type",
            "yardline_100", "air_yards", "rush_attempt", "two_point_attempt",
            "receiver_player_id", "rusher_player_id", "passer_player_id", "qb_scramble",
            "down", "half_seconds_remaining", "wp", "xpass", "pass", "qb_epa", "cpoe",
            "receiving_yards", "rushing_yards", "run_location", "sack", "qb_hit",
            "yards_after_catch", "xyac_mean_yardage", "qtr", "td_player_id", "first_down");

    private static final String PASS = "pass";

    @Override
    public FeedId id() {
        return FeedId.PLAY_BY_PLAY;
    }

    @Override
    public String documentName() {
        return "nflverse-play-by-play";
    }

    @Override
    public String tag() {
        return "pbp";
    }

    @Override
    public String asset(String season) {
        return "play_by_play_%s.csv".formatted(season);
    }

    @Override
    public SeasonRule seasonRule() {
        return SeasonRule.LAST_PLAYED;
    }

    @Override
    public Grain<PlayByPlay.Row> grain() {
        return new Grain.PerGame<>(PlayByPlay.Row::week, PlayByPlay.Row::gameId);
    }

    @Override
    public List<PlayByPlay.Row> read(Basis basis, Stream<Csv.Row> rows) {
        List<PlayByPlay.Row> kept = new ArrayList<>();
        Map<GameTeam, PlayByPlay.NeutralPlays> neutral = new LinkedHashMap<>();
        WipedTouchdowns wiped = new WipedTouchdowns();
        rows.forEach(row -> {
            requireColumns(row, COLUMNS);
            requireColumns(row, ScoringExtras.COLUMNS);
            requireColumns(row, WipedTouchdowns.COLUMNS);
            if (!REGULAR_SEASON.equals(row.text("season_type"))) {
                return;
            }
            kept.addAll(ScoringExtras.of(row));
            wiped.see(row);
            Double yardline = optionalNumber(row, "yardline_100");
            if (!PLAYS.contains(row.text("play_type"))
                    || row.integer("two_point_attempt") == 1
                    || yardline == null) {
                return;
            }
            neutralPlay(row).ifPresent(play -> neutral.merge(
                    new GameTeam(play.gameId(), play.team()), play, PlayByPlayFeed::sum));
            Double scrambleFlag = optionalNumber(row, "qb_scramble");
            boolean scramble = scrambleFlag != null && scrambleFlag == 1;
            if (PASS.equals(row.text("play_type")) || scramble) {
                String passer = row.text(scramble ? "rusher_player_id" : "passer_player_id");
                kept.add(new PlayByPlay.Dropback(row.text("game_id"), row.text("play_id"),
                        row.integer("week"), NflTeams.normalize(row.text("posteam")),
                        NflTeams.normalize(row.text("defteam")), blankOrNa(passer) ? null : passer,
                        scramble, optionalNumber(row, "qb_epa"), optionalNumber(row, "cpoe"),
                        row.integer("sack") == 1, row.integer("qb_hit") == 1));
            }
            String receiver = row.text("receiver_player_id");
            if (!blankOrNa(receiver)) {
                kept.add(opportunity(row, PlayByPlay.Kind.TARGET, receiver, yardline,
                        optionalInteger(row, "air_yards"),
                        optionalInteger(row, "receiving_yards"), null,
                        overExpectedAfterCatch(row)));
            }
            String rusher = row.text("rusher_player_id");
            if (!blankOrNa(rusher) && row.integer("rush_attempt") == 1) {
                kept.add(opportunity(row, PlayByPlay.Kind.CARRY, rusher, yardline, null,
                        optionalInteger(row, "rushing_yards"),
                        runSide(row.text("run_location")), null));
            }
        });
        kept.addAll(neutral.values());
        kept.addAll(wiped.found());
        return kept;
    }

    private static Optional<PlayByPlay.NeutralPlays> neutralPlay(Csv.Row row) {
        Double winProbability = optionalNumber(row, "wp");
        Double secondsLeft = optionalNumber(row, "half_seconds_remaining");
        Double expectedPass = optionalNumber(row, "xpass");
        if (winProbability == null || secondsLeft == null || expectedPass == null
                || winProbability < PlayByPlay.NEUTRAL_MIN_WIN_PROBABILITY
                || winProbability > PlayByPlay.NEUTRAL_MAX_WIN_PROBABILITY
                || secondsLeft <= PlayByPlay.TWO_MINUTE_DRILL_SECONDS) {
            return Optional.empty();
        }
        return Optional.of(new PlayByPlay.NeutralPlays(row.text("game_id"), row.integer("week"),
                NflTeams.normalize(row.text("posteam")), 1, row.integer("pass"), expectedPass));
    }

    private static PlayByPlay.NeutralPlays sum(PlayByPlay.NeutralPlays first,
            PlayByPlay.NeutralPlays second) {
        return new PlayByPlay.NeutralPlays(first.gameId(), first.week(), first.team(),
                first.plays() + second.plays(), first.passes() + second.passes(),
                first.expectedPasses() + second.expectedPasses());
    }

    static Integer optionalInteger(Csv.Row row, String column) {
        Double number = optionalNumber(row, column);
        return number == null ? null : number.intValue();
    }

    static Double roundedWinProbability(Csv.Row row, String column) {
        Double probability = optionalNumber(row, column);
        return probability == null ? null : Math.round(probability * 1000) / 1000.0;
    }

    private record GameTeam(String gameId, String team) {
    }

    private static PlayByPlay.Opportunity opportunity(Csv.Row row, PlayByPlay.Kind kind,
            String gsisId, double yardline, Integer airYards, Integer yards,
            PlayByPlay.RunSide side, Double overExpectedAfterCatch) {
        boolean gained = yards != null;
        return new PlayByPlay.Opportunity(row.text("game_id"), row.text("play_id"),
                row.integer("week"), NflTeams.normalize(row.text("posteam")),
                NflTeams.normalize(row.text("defteam")), kind, gsisId, (int) yardline, airYards,
                optionalInteger(row, "down"), optionalInteger(row, "half_seconds_remaining"),
                yards, side, overExpectedAfterCatch,
                gained ? optionalInteger(row, "qtr") : null,
                gained ? roundedWinProbability(row, "wp") : null,
                gained && gsisId.equals(row.text("td_player_id")) ? true : null,
                gained && row.integer("first_down") == 1 ? true : null);
    }

    private static Double overExpectedAfterCatch(Csv.Row row) {
        Double gained = optionalNumber(row, "yards_after_catch");
        Double expected = optionalNumber(row, "xyac_mean_yardage");
        return gained == null || expected == null ? null
                : Math.round((gained - expected) * 10) / 10.0;
    }

    private static PlayByPlay.RunSide runSide(String location) {
        return switch (location) {
            case "left" -> PlayByPlay.RunSide.LEFT;
            case "middle" -> PlayByPlay.RunSide.MIDDLE;
            case "right" -> PlayByPlay.RunSide.RIGHT;
            default -> null;
        };
    }

    @Override
    public int contentVersion() {
        return 8;
    }

    @Override
    public PlayByPlay document(Basis basis, Instant assetUpdatedAt, Instant checkedAt,
            List<PlayByPlay.Row> rows, Coverage coverage) {
        List<PlayByPlay.Opportunity> opportunities = new ArrayList<>();
        List<PlayByPlay.Dropback> dropbacks = new ArrayList<>();
        List<PlayByPlay.NeutralPlays> neutralPlays = new ArrayList<>();
        List<PlayByPlay.Extra> extras = new ArrayList<>();
        List<PlayByPlay.WipedTouchdown> wiped = new ArrayList<>();
        for (PlayByPlay.Row row : rows) {
            switch (row) {
                case PlayByPlay.Opportunity opportunity -> opportunities.add(opportunity);
                case PlayByPlay.Dropback dropback -> dropbacks.add(dropback);
                case PlayByPlay.NeutralPlays neutral -> neutralPlays.add(neutral);
                case PlayByPlay.Extra extra -> extras.add(extra);
                case PlayByPlay.WipedTouchdown touchdown -> wiped.add(touchdown);
            }
        }
        return new PlayByPlay(basis.season(), basis.priorSeasonFinal(), assetUpdatedAt, checkedAt,
                coverage, opportunities, dropbacks, neutralPlays, extras, wiped);
    }

    @Override
    public PlayByPlay recheck(PlayByPlay current, Basis basis, Instant checkedAt) {
        return new PlayByPlay(basis.season(), basis.priorSeasonFinal(), current.assetUpdatedAt(),
                checkedAt, current.coverage(), current.rows(), current.dropbacks(),
                current.neutralPlays(), current.extras(), current.wipedTouchdowns());
    }

    @Override
    public Class<PlayByPlay> type() {
        return PlayByPlay.class;
    }
}
