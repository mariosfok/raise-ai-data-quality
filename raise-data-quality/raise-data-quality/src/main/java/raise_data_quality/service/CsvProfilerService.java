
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
            Double standardDeviation,
            Double q1,
            Double median,
            Double q3,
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

        for (List<String> row : table.rows()) {

            totalRows++;

            for (int columnIndex = 0;
                 columnIndex < accumulators.size();
                 columnIndex++) {

                String value = columnIndex < row.size()
                        ? row.get(columnIndex)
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


    // Build dataset profile.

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


    // Accumulates statistics for one column.

    public static class ColumnAccumulator {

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

        // Welford's online algorithm.
        private long numericCount;
        private double numericMean;
        private double numericM2;
        private boolean numericStatsOverflow;

        // P² quantile estimators.
        private final P2QuantileEstimator q1Estimator =
                new P2QuantileEstimator(0.25);

        private final P2QuantileEstimator medianEstimator =
                new P2QuantileEstimator(0.50);

        private final P2QuantileEstimator q3Estimator =
                new P2QuantileEstimator(0.75);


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

                // Update statistics using Welford's algorithm.
                numericCount++;

                double delta = number - numericMean;
                numericMean += delta / numericCount;

                double delta2 = number - numericMean;
                numericM2 += delta * delta2;

                if (!Double.isFinite(numericMean)
                        || !Double.isFinite(numericM2)) {

                    numericStatsOverflow = true;
                }

                // Update quantile estimators.
                q1Estimator.add(number);
                medianEstimator.add(number);
                q3Estimator.add(number);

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


        // Build the final column profile.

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
                    numericCount == 0 || numericStatsOverflow
                            ? null
                            : numericMean;

            // Sample standard deviation (n - 1).
            Double standardDeviation =
                    numericCount < 2 || numericStatsOverflow
                            ? null
                            : Math.sqrt(
                            Math.max(
                                    0.0,
                                    numericM2 / (numericCount - 1)
                            )
                    );

            // Quantile estimates.
            Double q1 = q1Estimator.getValue();
            Double median = medianEstimator.getValue();
            Double q3 = q3Estimator.getValue();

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
                    standardDeviation,
                    q1,
                    median,
                    q3,
                    Collections.unmodifiableMap(
                            new LinkedHashMap<>(valueCounts)
                    ),
                    distinctCountExact,
                    valueCountsTruncated,
                    missingPercentage
            );
        }
    }


    // P² online quantile estimator.
    // Uses a fixed number of markers instead of storing
    // every numeric value in memory.

    private static class P2QuantileEstimator {

        private final double probability;

        private final List<Double> initialValues = new ArrayList<>();

        private final double[] heights = new double[5];
        private final double[] positions = new double[5];
        private final double[] desiredPositions = new double[5];
        private final double[] increments = new double[5];

        private long count;


        public P2QuantileEstimator(double probability) {

            if (probability <= 0 || probability >= 1) {
                throw new IllegalArgumentException(
                        "Probability must be between 0 and 1"
                );
            }

            this.probability = probability;

            increments[0] = 0;
            increments[1] = probability / 2;
            increments[2] = probability;
            increments[3] = (1 + probability) / 2;
            increments[4] = 1;
        }


        public void add(double value) {

            count++;

            // Collect the first five values.
            if (initialValues.size() < 5) {

                initialValues.add(value);

                if (initialValues.size() == 5) {
                    initialize();
                }

                return;
            }

            int k;

            if (value < heights[0]) {

                heights[0] = value;
                k = 0;

            } else if (value >= heights[4]) {

                heights[4] = value;
                k = 3;

            } else {

                k = 0;

                while (k < 3 && value >= heights[k + 1]) {
                    k++;
                }
            }

            // Update actual marker positions.
            for (int i = k + 1; i < 5; i++) {
                positions[i]++;
            }

            // Update desired marker positions.
            for (int i = 0; i < 5; i++) {
                desiredPositions[i] += increments[i];
            }

            // Adjust the internal markers.
            for (int i = 1; i <= 3; i++) {

                double difference =
                        desiredPositions[i] - positions[i];

                int direction = difference >= 1 ? 1 : -1;

                boolean canMove =
                        (difference >= 1
                                && positions[i + 1] - positions[i] > 1)
                                ||
                                (difference <= -1
                                        && positions[i - 1] - positions[i] < -1);

                if (!canMove) {
                    continue;
                }

                double newHeight =
                        parabolicEstimate(i, direction);

                if (newHeight > heights[i - 1]
                        && newHeight < heights[i + 1]) {

                    heights[i] = newHeight;

                } else {

                    heights[i] = linearEstimate(i, direction);
                }

                positions[i] += direction;
            }
        }


        // Initialize the five markers.

        private void initialize() {

            initialValues.sort(Double::compareTo);

            for (int i = 0; i < 5; i++) {

                heights[i] = initialValues.get(i);
                positions[i] = i + 1;
            }

            desiredPositions[0] = 1;
            desiredPositions[1] = 1 + 2 * probability;
            desiredPositions[2] = 1 + 4 * probability;
            desiredPositions[3] = 3 + 2 * probability;
            desiredPositions[4] = 5;
        }


        // Parabolic marker adjustment.

        private double parabolicEstimate(int i, int direction) {

            double previous = positions[i] - positions[i - 1];
            double next = positions[i + 1] - positions[i];

            return heights[i] + direction
                    / (previous + next)
                    * (
                    (previous + direction)
                            * (heights[i + 1] - heights[i]) / next
                            +
                            (next - direction)
                                    * (heights[i] - heights[i - 1]) / previous
            );
        }


        // Linear marker adjustment.

        private double linearEstimate(int i, int direction) {

            return heights[i] + direction
                    * (heights[i + direction] - heights[i])
                    / (positions[i + direction] - positions[i]);
        }


        // Return the estimated quantile.

        public Double getValue() {

            if (count == 0) {
                return null;
            }

            // For fewer than five values, calculate
            // the percentile using linear interpolation.
            if (count < 5) {

                List<Double> sorted =
                        new ArrayList<>(initialValues);

                sorted.sort(Double::compareTo);

                double index =
                        probability * (sorted.size() - 1);

                int lower = (int) Math.floor(index);
                int upper = (int) Math.ceil(index);

                if (lower == upper) {
                    return sorted.get(lower);
                }

                double fraction = index - lower;

                return sorted.get(lower)
                        + fraction
                        * (sorted.get(upper) - sorted.get(lower));
            }

            // P² estimates the requested percentile
            // using the central marker.
            return heights[2];
        }
    }


    // Infer column data type.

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


    // Check whether a value represents a date.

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


    // Methods used by external profiling flows.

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

        return buildProfile(
                filename,
                totalRows,
                validRows,
                columnCount,
                accumulators,
                malformedRowCount,
                malformedRowSamples
        );
    }
}
