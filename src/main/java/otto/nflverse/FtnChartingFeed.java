package otto.nflverse;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static otto.nflverse.FeedRows.blankOrNa;
import static otto.nflverse.FeedRows.optionalNumber;
import static otto.nflverse.FeedRows.requireColumns;

final class FtnChartingFeed implements FeedSpec<FtnCharting.Play, FtnCharting> {

    private static final Set<String> COLUMNS = Set.of(
            "nflverse_game_id", "week", "nflverse_play_id", "date_pulled", "read_thrown",
            "n_blitzers", "n_pass_rushers", "qb_location", "n_defense_box", "is_motion",
            "is_play_action", "is_rpo", "is_screen_pass", "is_no_huddle", "is_qb_fault_sack",
            "is_catchable_ball", "is_drop", "is_contested_ball");

    private static final String NO_THROW = "0";

    private static final String TRUE = "TRUE";

    @Override
    public FeedId id() {
        return FeedId.FTN_CHARTING;
    }

    @Override
    public String documentName() {
        return "nflverse-ftn-charting";
    }

    @Override
    public String tag() {
        return "ftn_charting";
    }

    @Override
    public String asset(String season) {
        return "ftn_charting_%s.csv".formatted(season);
    }

    @Override
    public SeasonRule seasonRule() {
        return SeasonRule.CURRENT;
    }

    @Override
    public Grain<FtnCharting.Play> grain() {
        return new Grain.PerGame<>(FtnCharting.Play::week, FtnCharting.Play::gameId);
    }

    @Override
    public List<FtnCharting.Play> read(Basis basis, Stream<Csv.Row> rows) {
        List<FtnCharting.Play> plays = new ArrayList<>();
        rows.forEach(row -> {
            requireColumns(row, COLUMNS);
            String gameId = row.text("nflverse_game_id");
            if (blankOrNa(gameId)) {
                return;
            }
            plays.add(new FtnCharting.Play(gameId, row.integer("week"),
                    datePulled(row.text("date_pulled")), readThrown(row.text("read_thrown")),
                    count(row, "n_blitzers"), snap(row),
                    new FtnCharting.Ball(flag(row, "is_catchable_ball"), flag(row, "is_drop"),
                            flag(row, "is_contested_ball"))));
        });
        return plays;
    }

    private static FtnCharting.Snap snap(Csv.Row row) {
        Integer box = count(row, "n_defense_box");
        return new FtnCharting.Snap(row.text("nflverse_play_id"),
                formation(row.text("qb_location").trim()), box == null || box == 0 ? null : box,
                flag(row, "is_motion"), flag(row, "is_play_action"), flag(row, "is_rpo"),
                flag(row, "is_screen_pass"), flag(row, "is_no_huddle"),
                count(row, "n_pass_rushers"), flag(row, "is_qb_fault_sack"));
    }

    private static FtnCharting.Formation formation(String location) {
        return switch (location) {
            case "S" -> FtnCharting.Formation.SHOTGUN;
            case "U" -> FtnCharting.Formation.UNDER_CENTER;
            case "P" -> FtnCharting.Formation.PISTOL;
            default -> null;
        };
    }

    private static boolean flag(Csv.Row row, String column) {
        return TRUE.equalsIgnoreCase(row.text(column).trim());
    }

    private static String readThrown(String value) {
        String code = value.trim();
        return blankOrNa(code) ? null : code;
    }

    /**
     * A count FTN writes as a whole number, sometimes with a trailing
     * ".0". A fraction is no count of players, so it fails the download
     * as drift rather than being cut down to the whole number below it.
     */
    private static Integer count(Csv.Row row, String column) {
        Double value = optionalNumber(row, column);
        if (value == null) {
            return null;
        }
        if (value != Math.rint(value)) {
            throw new IllegalStateException("schema drift: %s \"%s\" is not a whole count"
                    .formatted(column, row.text(column)));
        }
        return value.intValue();
    }

    private static Instant datePulled(String value) {
        try {
            return Instant.parse(value.trim());
        } catch (DateTimeParseException unreadable) {
            throw new IllegalStateException(
                    "schema drift: date_pulled \"%s\" is not an instant".formatted(value));
        }
    }

    @Override
    public Optional<Instant> stamp(FtnCharting.Play play) {
        return Optional.of(play.datePulled());
    }

    /**
     * A game's content is everything FTN charted on each play. A bulk re-pull
     * moves every stamp and changes nothing here.
     */
    @Override
    public Object content(FtnCharting.Play play) {
        return new ChartedPlay(play.readThrown(), play.blitzers(), play.snap(), play.ball());
    }

    private record ChartedPlay(String readThrown, Integer blitzers, FtnCharting.Snap snap,
            FtnCharting.Ball ball) {
    }

    @Override
    public int contentVersion() {
        return 5;
    }

    @Override
    public FtnCharting document(Basis basis, Instant assetUpdatedAt, Instant checkedAt,
            List<FtnCharting.Play> rows, Coverage coverage) {
        List<FtnCharting.Read> reads = rows.stream()
                .filter(play -> play.readThrown() != null && !NO_THROW.equals(play.readThrown()))
                .map(play -> new FtnCharting.Read(play.gameId(), play.snap().playId(),
                        play.readThrown()))
                .toList();
        List<FtnCharting.Dropback> dropbacks = rows.stream()
                .filter(FtnChartingFeed::dropback)
                .map(play -> new FtnCharting.Dropback(play.gameId(), play.snap().playId(),
                        play.blitzers()))
                .toList();
        List<FtnCharting.Game> games = rows.stream()
                .filter(play -> play.snap().formation() != null || play.snap().box() != null
                        || dropback(play))
                .collect(Collectors.groupingBy(FtnCharting.Play::gameId, TreeMap::new,
                        Collectors.mapping(FtnCharting.Play::snap, Collectors.toList())))
                .entrySet().stream()
                .map(game -> new FtnCharting.Game(game.getKey(), game.getValue()))
                .toList();
        List<FtnCharting.Throws> throwsByGame = rows.stream()
                .collect(Collectors.groupingBy(FtnCharting.Play::gameId, TreeMap::new,
                        Collectors.toList()))
                .entrySet().stream()
                .map(game -> new FtnCharting.Throws(game.getKey(),
                        playIds(game.getValue(), FtnCharting.Ball::catchable),
                        playIds(game.getValue(), FtnCharting.Ball::dropped),
                        playIds(game.getValue(), FtnCharting.Ball::contested)))
                .toList();
        return new FtnCharting(basis.season(), assetUpdatedAt, checkedAt, coverage, reads,
                dropbacks, games, throwsByGame);
    }

    private static List<String> playIds(List<FtnCharting.Play> plays,
            Predicate<FtnCharting.Ball> judged) {
        return plays.stream().filter(play -> judged.test(play.ball()))
                .map(play -> play.snap().playId()).toList();
    }

    @Override
    public FtnCharting recheck(FtnCharting current, Basis basis, Instant checkedAt) {
        return new FtnCharting(basis.season(), current.assetUpdatedAt(), checkedAt,
                current.coverage(), current.reads(), current.dropbacks(),
                current.games(), current.throwsByGame());
    }

    /**
     * FTN counts pass rushers only on plays where the quarterback dropped
     * back: passes, sacks and scrambles. Runs, kicks and kneels carry 0.
     */
    private static boolean dropback(FtnCharting.Play play) {
        Integer rushers = play.snap().passRushers();
        return rushers != null && rushers > 0 && play.blitzers() != null;
    }

    @Override
    public Class<FtnCharting> type() {
        return FtnCharting.class;
    }
}
