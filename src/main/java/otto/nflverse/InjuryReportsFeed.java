package otto.nflverse;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import otto.nflverse.InjuryReports.GameStatus;
import otto.nflverse.InjuryReports.Practice;

import static otto.nflverse.FeedRows.blankOrNa;
import static otto.nflverse.FeedRows.requireColumns;

final class InjuryReportsFeed implements FeedSpec<InjuryReports.Listing, InjuryReports> {

    private static final Set<String> COLUMNS = Set.of("season_type", "team", "week", "gsis_id",
            "position", "report_primary_injury", "report_status", "practice_primary_injury",
            "practice_status");

    private static final Set<String> POSITIONS = Set.of("QB", "RB", "WR", "TE");

    /** How the file writes a day off for rest or a personal matter in its injury columns. */
    private static final String NOT_AN_INJURY = "Not injury related";

    private static final Map<String, Practice> PRACTICE = Map.of(
            "Full Participation in Practice", Practice.FULL,
            "Limited Participation in Practice", Practice.LIMITED,
            "Did Not Participate In Practice", Practice.DID_NOT_PRACTICE);

    private static final Map<String, GameStatus> STATUS = Map.of(
            "Questionable", GameStatus.QUESTIONABLE,
            "Doubtful", GameStatus.DOUBTFUL,
            "Out", GameStatus.OUT);

    @Override
    public FeedId id() {
        return FeedId.INJURY_REPORTS;
    }

    @Override
    public String documentName() {
        return "nflverse-injury-reports";
    }

    @Override
    public String tag() {
        return "injuries";
    }

    @Override
    public String asset(String season) {
        return "injuries_%s.csv".formatted(season);
    }

    @Override
    public SeasonRule seasonRule() {
        return SeasonRule.CURRENT;
    }

    @Override
    public Grain<InjuryReports.Listing> grain() {
        return new Grain.Whole<>();
    }

    @Override
    public List<InjuryReports.Listing> read(Basis basis, Stream<Csv.Row> rows) {
        List<InjuryReports.Listing> listings = new ArrayList<>();
        rows.forEach(row -> {
            requireColumns(row, COLUMNS);
            if (!"REG".equals(row.text("season_type")) || blankOrNa(row.text("gsis_id"))
                    || !POSITIONS.contains(row.text("position"))) {
                return;
            }
            String injury = blankOrNa(row.text("report_primary_injury"))
                    ? row.text("practice_primary_injury") : row.text("report_primary_injury");
            listings.add(new InjuryReports.Listing(row.integer("week"), row.text("gsis_id"),
                    NflTeams.normalize(row.text("team")),
                    blankOrNa(injury) || injury.startsWith(NOT_AN_INJURY) ? null : injury,
                    PRACTICE.get(row.text("practice_status")),
                    STATUS.get(row.text("report_status"))));
        });
        return listings;
    }

    @Override
    public InjuryReports document(Basis basis, Instant assetUpdatedAt, Instant checkedAt,
            List<InjuryReports.Listing> rows, Coverage coverage) {
        return new InjuryReports(basis.season(), assetUpdatedAt, checkedAt, coverage, rows);
    }

    @Override
    public InjuryReports recheck(InjuryReports current, Basis basis, Instant checkedAt) {
        return new InjuryReports(basis.season(), current.assetUpdatedAt(), checkedAt,
                current.coverage(), current.rows());
    }

    @Override
    public Class<InjuryReports> type() {
        return InjuryReports.class;
    }
}
