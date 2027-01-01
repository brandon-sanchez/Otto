package otto.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.stream.IntStream;

import dev.hardwood.InMemoryOutputFile;
import dev.hardwood.OutputFile;
import dev.hardwood.metadata.LogicalType;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ListBuilder;
import dev.hardwood.writer.ParquetFileWriter;
import dev.hardwood.writer.StructBuilder;

/**
 * One deal as nflverse's contract file lists it.
 *
 * @param team the team's nickname, or "KC/IND" for a player traded since he signed
 * @param paidThrough the last season it pays him for
 * @param voidYears the unpaid seasons listed after that one
 */
public record Contract(String gsisId, String position, String team, boolean active, int signed,
        int years, double guaranteed, int entered, int paidThrough, int voidYears) {

    private static final RepetitionType OPTIONAL = RepetitionType.OPTIONAL;

    /** The deal a player entered the NFL on. */
    public static Contract rookie(String gsisId, String position, int entered, int years) {
        return new Contract(gsisId, position, "Chargers", true, entered, years, 0.3, entered,
                entered + years - 1, 0);
    }

    /** A later deal for a player who entered the NFL in 2020. */
    public static Contract signed(String gsisId, String position, int signed, int years,
            double guaranteed) {
        return new Contract(gsisId, position, "Chargers", true, signed, years, guaranteed, 2020,
                signed + years - 1, 0);
    }

    public Contract paidThrough(int season) {
        return new Contract(gsisId, position, team, active, signed, years, guaranteed, entered,
                season, voidYears);
    }

    public Contract withVoidYears(int count) {
        return new Contract(gsisId, position, team, active, signed, years, guaranteed, entered,
                paidThrough, count);
    }

    public Contract traded() {
        return new Contract(gsisId, position, "KC/IND", active, signed, years, guaranteed,
                entered, paidThrough, voidYears);
    }

    public Contract expired() {
        return new Contract(gsisId, position, team, false, signed, years, guaranteed, entered,
                paidThrough, voidYears);
    }

    /** Returns the bytes of the file that holds these deals. */
    public static byte[] parquet(Contract... deals) {
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetFileWriter writer = ParquetFileWriter.create(file, schema())) {
            for (Contract deal : deals) {
                writer.rowWriter().writeRow(deal::write);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        ByteBuffer written = file.buffer();
        byte[] bytes = new byte[written.remaining()];
        written.get(bytes);
        return bytes;
    }

    private static FileSchema schema() {
        return FileSchema.builder("contracts")
                .primitive("gsis_id", LogicalType.string(), OPTIONAL)
                .primitive("position", LogicalType.string(), OPTIONAL)
                .primitive("team", LogicalType.string(), OPTIONAL)
                .primitive("is_active", PhysicalType.BOOLEAN, OPTIONAL)
                .primitive("year_signed", PhysicalType.INT32, OPTIONAL)
                .primitive("years", PhysicalType.INT32, OPTIONAL)
                .primitive("guaranteed", PhysicalType.DOUBLE, OPTIONAL)
                .primitive("draft_year", PhysicalType.INT32, OPTIONAL)
                .list("season_history", OPTIONAL, entry -> entry.struct(OPTIONAL, season -> season
                        .primitive("year", LogicalType.string(), OPTIONAL)
                        .primitive("cash_paid", PhysicalType.DOUBLE, OPTIONAL)))
                .build();
    }

    private void write(StructBuilder row) {
        row.setString("gsis_id", gsisId).setString("position", position).setString("team", team)
                .setBoolean("is_active", active).setInt("year_signed", signed)
                .setInt("years", years).setDouble("guaranteed", guaranteed)
                .setInt("draft_year", entered).setList("season_history", seasons -> {
                    IntStream.rangeClosed(entered, paidThrough)
                            .forEach(year -> season(seasons, String.valueOf(year), 1.5));
                    IntStream.rangeClosed(1, voidYears).forEach(extra ->
                            season(seasons, String.valueOf(paidThrough + extra), 0));
                    season(seasons, "Total", 1.5 * (paidThrough - entered + 1));
                });
    }

    private static void season(ListBuilder seasons, String year, double cash) {
        seasons.addStruct(season -> season.setString("year", year).setDouble("cash_paid", cash));
    }
}
