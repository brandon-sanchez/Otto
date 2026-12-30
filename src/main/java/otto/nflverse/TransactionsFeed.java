package otto.nflverse;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static otto.nflverse.FeedRows.blankOrNa;
import static otto.nflverse.FeedRows.requireColumns;

final class TransactionsFeed implements FeedSpec<Transactions.Move, Transactions> {

    private static final Set<String> COLUMNS = Set.of(
            "date", "transaction_code", "gsis_id", "from_team", "to_team");

    /**
     * The NFL's own transaction codes. A free agent, an unrestricted free
     * agent and a practice-squad player each have their own signing codes.
     */
    private static final Map<String, Transactions.Kind> KINDS = Map.of(
            "TR01", Transactions.Kind.TRADED,
            "FA01", Transactions.Kind.SIGNED,
            "FA02", Transactions.Kind.SIGNED,
            "PS01", Transactions.Kind.SIGNED,
            "PS07", Transactions.Kind.SIGNED,
            "RE01", Transactions.Kind.INJURED_RESERVE);

    @Override
    public FeedId id() {
        return FeedId.TRANSACTIONS;
    }

    @Override
    public String documentName() {
        return "nflverse-transactions";
    }

    @Override
    public String tag() {
        return "transactions";
    }

    @Override
    public String asset(String season) {
        return "transactions_%s.csv".formatted(season);
    }

    @Override
    public SeasonRule seasonRule() {
        return SeasonRule.CURRENT;
    }

    @Override
    public Grain<Transactions.Move> grain() {
        return new Grain.Whole<>();
    }

    @Override
    public List<Transactions.Move> read(Basis basis, Stream<Csv.Row> rows) {
        List<Transactions.Move> moves = new ArrayList<>();
        rows.forEach(row -> {
            requireColumns(row, COLUMNS);
            Transactions.Kind kind = KINDS.get(row.text("transaction_code"));
            String gsisId = row.text("gsis_id");
            boolean signed = kind == Transactions.Kind.SIGNED;
            String from = row.text("from_team");
            String to = row.text("to_team");
            if (kind == null || blankOrNa(gsisId) || blankOrNa(to)
                    || blankOrNa(from) && !signed) {
                return;
            }
            moves.add(new Transactions.Move(gsisId, date(row.text("date")), kind,
                    signed ? "" : NflTeams.normalize(from), NflTeams.normalize(to)));
        });
        return moves;
    }

    private static LocalDate date(String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException drifted) {
            throw new IllegalStateException("transaction date \"%s\" is not a date"
                    .formatted(value), drifted);
        }
    }

    @Override
    public int contentVersion() {
        return 2;
    }

    @Override
    public Transactions document(Basis basis, Instant assetUpdatedAt, Instant checkedAt,
            List<Transactions.Move> rows, Coverage coverage) {
        return new Transactions(basis.season(), assetUpdatedAt, checkedAt, coverage, rows);
    }

    @Override
    public Transactions recheck(Transactions current, Basis basis, Instant checkedAt) {
        return new Transactions(basis.season(), current.assetUpdatedAt(), checkedAt,
                current.coverage(), current.rows());
    }

    @Override
    public Class<Transactions> type() {
        return Transactions.class;
    }
}
