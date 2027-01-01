package otto.nflverse;

import java.io.InputStream;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static otto.nflverse.FeedRows.KEPT_POSITIONS;
import static otto.nflverse.FeedRows.blankOrNa;
import static otto.nflverse.FeedRows.optionalNumber;

final class ContractsFeed implements FeedSpec<Contracts.Deal, Contracts> {

    private static final List<String> COLUMNS = List.of("gsis_id", "position", "team",
            "year_signed", "years", "guaranteed", "draft_year");

    private static final List<String> SEASON_COLUMNS = List.of("year", "cash_paid");

    /** The list's last entry, which sums the others. */
    private static final String TOTAL = "Total";

    private static final BinaryOperator<Contracts.Deal> LATEST = BinaryOperator.maxBy(
            Comparator.comparingInt(Contracts.Deal::signed)
                    .thenComparingInt(Contracts.Deal::through));

    @Override
    public FeedId id() {
        return FeedId.CONTRACTS;
    }

    @Override
    public String documentName() {
        return "nflverse-contracts";
    }

    @Override
    public String tag() {
        return "contracts";
    }

    /** nflverse's CSV of this file leaves out the season-by-season pay. */
    @Override
    public String asset(String season) {
        return "historical_contracts.parquet";
    }

    @Override
    public SeasonRule seasonRule() {
        return SeasonRule.CURRENT;
    }

    @Override
    public Grain<Contracts.Deal> grain() {
        return new Grain.Whole<>();
    }

    @Override
    public Stream<Csv.Row> rows(InputStream body) {
        return ParquetRows.perEntry(body, "is_active", COLUMNS, "season_history",
                SEASON_COLUMNS);
    }

    /**
     * Keeps one deal per player. Seasons a deal pays nothing for are void
     * years, which teams add to spread a bonus and nobody plays under, so
     * the last paid season is the deal's last.
     */
    @Override
    public List<Contracts.Deal> read(Basis basis, Stream<Csv.Row> rows) {
        Map<String, Contracts.Deal> deals = rows
                .filter(row -> KEPT_POSITIONS.contains(row.text("position"))
                        && !blankOrNa(row.text("gsis_id")) && paidSeason(row))
                .map(ContractsFeed::deal)
                .collect(Collectors.toMap(Contracts.Deal::gsisId, deal -> deal, LATEST,
                        TreeMap::new));
        if (deals.isEmpty()) {
            throw new IllegalStateException("schema drift: no player has a paid season");
        }
        return List.copyOf(deals.values());
    }

    private static boolean paidSeason(Csv.Row row) {
        return !TOTAL.equals(row.text("year")) && row.number("cash_paid") > 0;
    }

    private static Contracts.Deal deal(Csv.Row row) {
        return new Contracts.Deal(row.text("gsis_id"), row.integer("year_signed"),
                row.integer("years"), optionalNumber(row, "guaranteed"), row.integer("year"),
                row.integer("draft_year"), row.text("team").contains("/"));
    }

    @Override
    public Contracts document(Basis basis, Instant assetUpdatedAt, Instant checkedAt,
            List<Contracts.Deal> rows, Coverage coverage) {
        return new Contracts(basis.season(), assetUpdatedAt, checkedAt, coverage, rows);
    }

    @Override
    public Contracts recheck(Contracts current, Basis basis, Instant checkedAt) {
        return new Contracts(basis.season(), current.assetUpdatedAt(), checkedAt,
                current.coverage(), current.rows());
    }

    @Override
    public Class<Contracts> type() {
        return Contracts.class;
    }
}
