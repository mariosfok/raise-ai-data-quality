
package raise_data_quality.service;

import org.springframework.stereotype.Service;
import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.csv.CsvBatchReader;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

@Service
public class CsvProfilerService {

    private static final int MAX_DISTINCT_VALUES = 10_000;
    private static final int MAX_FREQUENCY_VALUES = 1_000;
    private static final int MAX_MALFORMED_ROW_SAMPLES = 20;

    public record ColumnProfile(
            String name,
            String inferredType,
            long totalRows,
            long emptyCount,
            long distinctCount,
            List<String> sampleValues,
            Map<String, Long> typeCounts,
            Double minValue,
            Double maxValue,
            Double meanValue,
            Map<String, Long> valueCounts,
            boolean distinctCountExact,
            boolean valueCountsTruncated,
            double missingPercentage
    ) {}

    public record DatasetProfile(
            String filename,
            long rowCount,
            int columnCount,
            List<ColumnProfile> columns,
            long malformedRowCount,
            List<Long> malformedRowSamples
    ) {}

    // Non-streaming profiling.

    public DatasetProfile profile(String filename, CsvTable table) {

        List<ColumnAccumulator> accumulators = new ArrayList<>();

        for (String header : table.header()) {
            accumulators.add(new ColumnAccumulator(header));
        }

        long totalRows = 0;

        for (int rowIndex = 0; rowIndex < table.rows().size(); rowIndex++) {

            totalRows++;

            for (int columnIndex = 0;
                 columnIndex < accumulators.size();
                 columnIndex++) {

                List<String> columnValues = table.column(columnIndex);

                String value = rowIndex < columnValues.size()
                        ? columnValues.get(rowIndex)
                        : "";

                accumulators.get(columnIndex).add(value);
            }
        }

        return buildProfile(
                filename,
                totalRows,
                totalRows,
                table.header().size(),
                accumulators,
                0,
                List.of()
        );
    }

    // Streaming profiling.

    public DatasetProfile profileStreaming(
            String filename,
            CsvBatchReader reader,
            int batchSize
    ) {

        if (batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Batch size must be greater than zero"
            );
        }

        List<String> headers = reader.getHeaders();

        List<ColumnAccumulator> accumulators = new ArrayList<>();

        for (String header : headers) {
            accumulators.add(new ColumnAccumulator(header));
        }

        long totalRows = 0;
        long validRows = 0;
        long malformedRowCount = 0;

        List<Long> malformedRowSamples = new ArrayList<>();

        while (true) {

            List<CsvBatchReader.CsvRow> batch =
                    reader.readBatch(batchSize);

            if (batch.isEmpty()) {
                break;
            }

            for (CsvBatchReader.CsvRow row : batch) {

                totalRows++;

                // Structural validation.
                if (!row.consistent()) {

                    malformedRowCount++;

                    if (malformedRowSamples.size()
                            < MAX_MALFORMED_ROW_SAMPLES) {

                        malformedRowSamples.add(row.rowNumber());
                    }

                    // Do not include malformed records
                    // in column statistics.
                    continue;
                }

                validRows++;

                // Profile only structurally valid records.
                for (int i = 0; i < accumulators.size(); i++) {

                    String value = row.values().get(i);

                    accumulators.get(i).add(value);
                }
            }
        }

        return buildProfile(
                filename,
                totalRows,
                validRows,
                headers.size(),
                accumulators,
                malformedRowCount,
                malformedRowSamples
        );
    }

    private DatasetProfile buildProfile(
            String filename,
            long totalRows,
            long validRows,
            int columnCount,
            List<ColumnAccumulator> accumulators,
            long malformedRowCount,
            List<Long> malformedRowSamples
    ) {

        List<ColumnProfile> columns = new ArrayList<>();

        for (ColumnAccumulator accumulator : accumulators) {
            columns.add(accumulator.toProfile(validRows));
        }

        return new DatasetProfile(
                filename,
                totalRows,
                columnCount,
                columns,
                malformedRowCount,
                List.copyOf(malformedRowSamples)
        );
    }

    public static class ColumnAccumulator{

        private final String name;

        private long emptyCount;
        private long integerCount;
        private long decimalCount;
        private long dateCount;
        private long booleanCount;
        private long textCount;

        private final Set<String> distinctValues =
                new LinkedHashSet<>();

        private final Map<String, Long> valueCounts =
                new LinkedHashMap<>();

        private boolean distinctCountExact = true;
        private boolean valueCountsTruncated;

        private Double minValue;
        private Double maxValue;

        private double numericSum;
        private long numericCount;
        private boolean numericSumOverflow;

        public ColumnAccumulator(String name) {
            this.name = name;
        }

        public void add(String value) {

            if (value == null || value.isBlank()) {
                emptyCount++;
                return;
            }

            // Distinct values with a memory limit.

            if (distinctValues.contains(value)) {

                // Already known.

            } else if (distinctValues.size() < MAX_DISTINCT_VALUES) {

                distinctValues.add(value);

            } else {

                distinctCountExact = false;
            }

            Double number = CsvTable.toNumber(value);

            if (number != null && Double.isFinite(number)) {

                if (number % 1 == 0) {
                    integerCount++;
                } else {
                    decimalCount++;
                }

                numericCount++;

                numericSum += number;

                if (!Double.isFinite(numericSum)) {
                    numericSumOverflow = true;
                }

                minValue = minValue == null
                        ? number
                        : Math.min(minValue, number);

                maxValue = maxValue == null
                        ? number
                        : Math.max(maxValue, number);

            } else if (isDate(value)) {

                dateCount++;

            } else if (value.equalsIgnoreCase("true")
                    || value.equalsIgnoreCase("false")) {

                booleanCount++;

            } else {

                textCount++;
            }

            // Keep frequencies up to the configured limit.

            if (valueCounts.containsKey(value)) {

                valueCounts.merge(value, 1L, Long::sum);

            } else if (valueCounts.size() < MAX_FREQUENCY_VALUES) {

                valueCounts.put(value, 1L);

            } else {

                valueCountsTruncated = true;
            }
        }

        private ColumnProfile toProfile(long totalRows) {

            long nonEmptyCount = totalRows - emptyCount;

            String inferredType = inferType(
                    nonEmptyCount,
                    integerCount,
                    decimalCount,
                    dateCount,
                    booleanCount,
                    textCount
            );

            Map<String, Long> typeCounts = new LinkedHashMap<>();

            typeCounts.put("integer", integerCount);
            typeCounts.put("decimal", decimalCount);
            typeCounts.put("date", dateCount);
            typeCounts.put("boolean", booleanCount);
            typeCounts.put("text", textCount);

            List<String> samples = distinctValues.stream()
                    .limit(5)
                    .toList();

            Double meanValue =
                    numericCount == 0 || numericSumOverflow
                            ? null
                            : numericSum / numericCount;

            double missingPercentage =
                    totalRows == 0
                            ? 0.0
                            : (emptyCount * 100.0) / totalRows;

            return new ColumnProfile(
                    name,
                    inferredType,
                    totalRows,
                    emptyCount,
                    distinctValues.size(),
                    samples,
                    Map.copyOf(typeCounts),
                    minValue,
                    maxValue,
                    meanValue,
                    Collections.unmodifiableMap(
                            new LinkedHashMap<>(valueCounts)
                    ),
                    distinctCountExact,
                    valueCountsTruncated,
                    missingPercentage
            );
        }
    }

    private static String inferType(
            long total,
            long integers,
            long decimals,
            long dates,
            long booleans,
            long texts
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

    private static boolean isDate(String value) {

        try {
            LocalDate.parse(
                    value,
                    DateTimeFormatter.ISO_LOCAL_DATE
            );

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
    public ColumnAccumulator newAccumulator(String name) {
        return new ColumnAccumulator(name);
    }

    public DatasetProfile buildProfileFromAccumulators(
            String filename,
            long totalRows,
            long validRows,
            int columnCount,
            List<ColumnAccumulator> accumulators,
            long malformedRowCount,
            List<Long> malformedRowSamples
    ) {
        return buildProfile(filename, totalRows, validRows, columnCount, accumulators, malformedRowCount, malformedRowSamples);
    }
}
