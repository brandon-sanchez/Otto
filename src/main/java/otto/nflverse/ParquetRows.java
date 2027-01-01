package otto.nflverse;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import dev.hardwood.InputFile;
import dev.hardwood.reader.FilterPredicate;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.reader.RowReader;
import dev.hardwood.row.PqList;
import dev.hardwood.row.PqStruct;
import dev.hardwood.schema.ColumnProjection;

/** Reads a Parquet release into the rows a CSV of the same data would give. */
final class ParquetRows {

    private ParquetRows() {
    }

    /**
     * Returns one row per entry of a nested list, with the record's own
     * columns repeated beside the entry's. A record whose list is empty
     * gives no rows, and a null reads as blank.
     *
     * @param onlyTrue a boolean column; records where it isn't true are skipped
     * @param columns the record's columns to keep
     * @param list the list column
     * @param entryColumns the columns of each list entry to keep, none
     *        sharing a name with {@code columns}
     * @throws RuntimeException when the file isn't Parquet or lacks a
     *         column asked for
     */
    static Stream<Csv.Row> perEntry(InputStream body, String onlyTrue, List<String> columns,
            String list, List<String> entryColumns) {
        List<String> names = Stream.concat(columns.stream(), entryColumns.stream()).toList();
        Map<String, Integer> index = new HashMap<>();
        names.forEach(name -> index.put(name, index.size()));
        List<Csv.Row> rows = new ArrayList<>();
        try (ParquetFileReader file = ParquetFileReader.open(
                        InputFile.of(ByteBuffer.wrap(body.readAllBytes())));
                RowReader records = file.buildRowReader()
                        .projection(projection(onlyTrue, columns, list, entryColumns))
                        .filter(FilterPredicate.eq(onlyTrue, true))
                        .build()) {
            while (records.hasNext()) {
                records.next();
                PqList entries = records.getList(list);
                if (entries == null) {
                    continue;
                }
                List<String> own = columns.stream().map(column -> text(records.getValue(column)))
                        .toList();
                for (PqStruct entry : entries.structs()) {
                    rows.add(new Csv.Row(index, Stream.concat(own.stream(), entryColumns.stream()
                            .map(column -> text(entry.getValue(column)))).toList()));
                }
            }
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
        return rows.stream();
    }

    private static ColumnProjection projection(String onlyTrue, List<String> columns, String list,
            List<String> entryColumns) {
        return ColumnProjection.columns(Stream.of(Stream.of(onlyTrue), columns.stream(),
                        entryColumns.stream().map(column -> list + ".list.element." + column))
                .flatMap(each -> each).toArray(String[]::new));
    }

    private static String text(Object value) {
        return Objects.toString(value, "");
    }
}
