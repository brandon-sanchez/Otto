package otto.nflverse;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static otto.nflverse.FeedRows.KEPT_POSITIONS;
import static otto.nflverse.FeedRows.REGULAR_SEASON;
import static otto.nflverse.FeedRows.blankOrNa;
import static otto.nflverse.FeedRows.requireColumns;

final class SnapCountsFeed implements FeedSpec<SnapCounts.SnapLine, SnapCounts> {

    private static final Set<String> COLUMNS = Set.of(
            "game_id", "pfr_player_id", "week", "game_type", "position", "team", "offense_snaps",
            "offense_pct");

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
            if (blankOrNa(pfrId) || !REGULAR_SEASON.equals(row.text("game_type"))
                    || !KEPT_POSITIONS.contains(row.text("position"))) {
                return;
            }
            try {
                double share = Double.parseDouble(row.text("offense_pct"));
                if (share >= 0.0 && share <= 1.0) {
                    lines.add(new SnapCounts.SnapLine(pfrId, row.text("position"),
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
        return 2;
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
