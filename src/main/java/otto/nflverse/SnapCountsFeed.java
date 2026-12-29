package otto.nflverse;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static otto.nflverse.FeedRows.REGULAR_SEASON;
import static otto.nflverse.FeedRows.blankOrNa;
import static otto.nflverse.FeedRows.requireColumns;

final class SnapCountsFeed implements FeedSpec<SnapCounts.SnapLine, SnapCounts> {

    /** The first content version whose rows include fullbacks. */
    static final int WITH_FULLBACKS = 3;

    private static final Set<String> COLUMNS = Set.of(
            "game_id", "pfr_player_id", "week", "game_type", "position", "team", "offense_snaps",
            "offense_pct");

    private static final Map<String, String> STORED_AS = Map.of("QB", "QB", "RB", "RB",
            "HB", "RB", "FB", "FB", "WR", "WR", "TE", "TE");

    @Override
    public FeedId id() {
        return FeedId.SNAP_COUNTS;
    }

    @Override
    public String documentName() {
        return "nflverse-snap-counts-new";
    }

    @Override
    public String tag() {
        return "snap_counts";
    }

    @Override
    public String asset(String season) {
        return "snap_counts_new_%s.csv".formatted(season);
    }

    @Override
    public SeasonRule seasonRule() {
        return SeasonRule.LAST_PLAYED;
    }

    @Override
    public Grain<SnapCounts.SnapLine> grain() {
        return new Grain.PerGame<>(SnapCounts.SnapLine::week, SnapCounts.SnapLine::gameId);
    }

    @Override
    public List<SnapCounts.SnapLine> read(Basis basis, Stream<Csv.Row> rows) {
        List<SnapCounts.SnapLine> lines = new ArrayList<>();
        rows.forEach(row -> {
            requireColumns(row, COLUMNS);
            String pfrId = row.text("pfr_player_id");
            String position = STORED_AS.get(row.text("position"));
            if (blankOrNa(pfrId) || !REGULAR_SEASON.equals(row.text("game_type"))
                    || position == null) {
                return;
            }
            try {
                double share = Double.parseDouble(row.text("offense_pct"));
                if (share >= 0.0 && share <= 1.0) {
                    lines.add(new SnapCounts.SnapLine(pfrId, position,
                            NflTeams.normalize(row.text("team")), row.integer("week"),
                            row.integer("offense_snaps"), share, row.text("game_id")));
                }
            } catch (NumberFormatException ignored) {
            }
        });
        return lines;
    }

    @Override
    public int contentVersion() {
        return WITH_FULLBACKS;
    }

    @Override
    public SnapCounts document(Basis basis, Instant assetUpdatedAt, Instant checkedAt,
            List<SnapCounts.SnapLine> rows, Coverage coverage) {
        return new SnapCounts(basis.season(), basis.priorSeasonFinal(), assetUpdatedAt, checkedAt,
                coverage, rows);
    }

    @Override
    public SnapCounts recheck(SnapCounts current, Basis basis, Instant checkedAt) {
        return new SnapCounts(basis.season(), basis.priorSeasonFinal(), current.assetUpdatedAt(),
                checkedAt, current.coverage(), current.rows());
    }

    @Override
    public Class<SnapCounts> type() {
        return SnapCounts.class;
    }
}
