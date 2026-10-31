
package raise_data_quality.service;

import org.springframework.stereotype.Service;
import raise_data_quality.quality.CsvTable;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

@Service
public class CsvProfilerService {

    public record ColumnProfile(
            String name,
            String inferredType,
            int totalRows,
            int emptyCount,
            int distinctCount,
            List<String> sampleValues,
            Map<String, Integer> typeCounts
    ) {}

    public record DatasetProfile(
            String filename,
            int rowCount,
            int columnCount,
            List<ColumnProfile> columns
    ) {}

    public DatasetProfile profile(String filename, CsvTable table) {

        List<ColumnProfile> columns = new ArrayList<>();

        for (int i = 0; i < table.header().size(); i++) {

            String columnName = table.header().get(i);
            List<String> values = table.column(i);

            int emptyCount = 0;
            int integerCount = 0;
            int decimalCount = 0;
            int dateCount = 0;
            int booleanCount = 0;
            int textCount = 0;

            Set<String> distinctValues = new LinkedHashSet<>();

            for (String value : values) {

                if (value.isBlank()) {
                    emptyCount++;
                    continue;
                }

                distinctValues.add(value);

                Double number = CsvTable.toNumber(value);

                if (number != null) {

                    if (number % 1 == 0) {
                        integerCount++;
                    } else {
                        decimalCount++;
                    }

                } else if (isDate(value)) {

                    dateCount++;

                } else if (value.equalsIgnoreCase("true")
                        || value.equalsIgnoreCase("false")) {

                    booleanCount++;

                } else {

                    textCount++;
                }
            }

            int nonEmptyCount = values.size() - emptyCount;

            String inferredType = inferType(
                    nonEmptyCount,
                    integerCount,
                    decimalCount,
                    dateCount,
                    booleanCount,
                    textCount
            );

            Map<String, Integer> typeCounts = new LinkedHashMap<>();

            typeCounts.put("integer", integerCount);
            typeCounts.put("decimal", decimalCount);
            typeCounts.put("date", dateCount);
            typeCounts.put("boolean", booleanCount);
            typeCounts.put("text", textCount);

            List<String> samples = distinctValues.stream()
                    .limit(5)
                    .toList();

            columns.add(new ColumnProfile(
                    columnName,
                    inferredType,
                    values.size(),
                    emptyCount,
                    distinctValues.size(),
                    samples,
                    typeCounts
            ));
        }

        return new DatasetProfile(
                filename,
                table.rows().size(),
                table.header().size(),
                columns
        );
    }

    private String inferType(
            int total,
            int integers,
            int decimals,
            int dates,
            int booleans,
            int texts
    ) {

        if (total == 0) {
            return "unknown";
        }

        if (integers + decimals == total) {
            return decimals == 0 ? "integer" : "number";
        }

        if (dates == total) {
            return "date";
        }

        if (booleans == total) {
            return "boolean";
        }

        if (texts == total) {
            return "string";
        }

        return "mixed";
    }

    private boolean isDate(String value) {

        try {
            LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE);
            return true;
        } catch (DateTimeParseException ignored) {
        }

        try {
            LocalDate.parse(
                    value,
                    DateTimeFormatter.ofPattern("dd/MM/uuuu")
            );
            return true;
        } catch (DateTimeParseException ignored) {
            return false;
        }
    }
}
