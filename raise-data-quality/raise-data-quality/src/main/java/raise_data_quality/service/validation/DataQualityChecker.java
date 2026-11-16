package raise_data_quality.service.validation;

import org.springframework.stereotype.Service;
import raise_data_quality.service.csv.CsvBatchReader;
import raise_data_quality.service.csv.CsvBatchReader.CsvRow;
import raise_data_quality.service.csv.CsvInputSupplier;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class DataQualityChecker {

    public static final int BATCH_SIZE = 100;
    private static final int MIN_VALUES = 3;
    private static final double TEXT_RATIO = 0.75;
    private static final int MAX_TRACKED_VALUES_PER_COL = 300;

    public record Finding(
            String dimension,
            String issue,
            int batch,
            String column,
            String value,
            String explanation,
            String recommendation,
            String severity
    ) {}

    public static class ValueLocation {
        public long count = 0;
        public final Set<Integer> batches = new LinkedHashSet<>();

        public void record(int batch) {
            count++;
            batches.add(batch);
        }
    }

    public record ValidationResult(
            List<Finding> findings,
            Map<String, Object> valueLocations
    ) {}

    private static class TypeStats {
        int numeric;
        int text;
        final List<String> numericSamples = new ArrayList<>();
    }

    private static final Pattern NUMERIC =
            Pattern.compile("[-+]?\\d+([.,]\\d+)?([eE][-+]?\\d+)?");

    private boolean isPureNumber(String value) {
        return NUMERIC.matcher(value).matches();
    }

    public ValidationResult validate(
            CsvInputSupplier csvSupplier,
            JsonNode payloadSchema,
            Map<String, String> mapping
    ) throws IOException {
        List<Finding> findings = new ArrayList<>();
        Map<String, TypeStats> typeStats = new HashMap<>();
        Map<String, Object> valueLocations = new LinkedHashMap<>();

        Set<String> required = new HashSet<>();
        for (JsonNode r : payloadSchema.path("required")) {
            required.add(r.asText());
        }

        List<String> header;
        try (CsvBatchReader reader = new CsvBatchReader(csvSupplier.open())) {
            header = reader.getHeaders();
            for (String h : header) {
                valueLocations.put(h, new LinkedHashMap<String, ValueLocation>());
            }

            int idIndex = -1;
            for (int i = 0; i < header.size(); i++) {
                if (header.get(i).equalsIgnoreCase("Id")) {
                    idIndex = i;
                    break;
                }
            }
            Set<String> seenIds = new HashSet<>();

            int batchNumber = 0;
            List<CsvRow> batch;
            while (!(batch = reader.readBatch(BATCH_SIZE)).isEmpty()) {
                batchNumber++;
                for (CsvRow record : batch) {
                    if (!record.consistent()) {
                        findings.add(new Finding(
                                "consistency",
                                "Malformed CSV record",
                                batchNumber,
                                null,
                                record.actualColumnCount() + "/" + record.expectedColumnCount(),
                                "Expected " + record.expectedColumnCount()
                                        + " columns but found " + record.actualColumnCount() + ".",
                                "Fix delimiter escaping or missing separators in malformed CSV rows.",
                                "high"
                        ));
                        continue;
                    }

                    for (int c = 0; c < header.size(); c++) {
                        String col = header.get(c);
                        String rawValue = c < record.values().size() ? record.values().get(c) : "";
                        String value = rawValue == null ? "" : rawValue.trim();

                        if (!value.isEmpty()) {
                            @SuppressWarnings("unchecked")
                            Map<String, ValueLocation> colMap =
                                    (Map<String, ValueLocation>) valueLocations.get(col);
                            ValueLocation loc = colMap.get(value);
                            if (loc != null) {
                                loc.record(batchNumber);
                            } else if (colMap.size() < MAX_TRACKED_VALUES_PER_COL) {
                                ValueLocation newLoc = new ValueLocation();
                                newLoc.record(batchNumber);
                                colMap.put(value, newLoc);
                            }
                        }

                        String field = mapping.get(col);
                        if (field == null) {
                            continue;
                        }
                        JsonNode rule = payloadSchema.path("properties").path(field);

                        if (rule.path("type").asText("").equals("string")
                                && !rule.has("pattern")
                                && !rule.has("enum")
                                && !value.isEmpty()) {
                            TypeStats stats = typeStats.computeIfAbsent(col, k -> new TypeStats());
                            if (isPureNumber(value)) {
                                stats.numeric++;
                                if (stats.numericSamples.size() < 20) {
                                    stats.numericSamples.add(value);
                                }
                            } else {
                                stats.text++;
                            }
                        }

                        if (value.isEmpty()) {
                            if (required.contains(field)) {
                                findings.add(new Finding(
                                        "completeness",
                                        "Missing required value",
                                        batchNumber,
                                        col,
                                        null,
                                        "Required field '" + field + "' is empty.",
                                        "Populate missing values for '" + col + "' or verify if nulls are permitted.",
                                        "high"
                                ));
                            }
                            continue;
                        }

                        checkValue(findings, rule, field, batchNumber, col, value);
                    }

                    if (idIndex >= 0 && idIndex < record.values().size()) {
                        String id = record.values().get(idIndex).trim();
                        if (!id.isEmpty() && !seenIds.add(id)) {
                            findings.add(new Finding(
                                    "uniqueness",
                                    "Duplicate identifier",
                                    batchNumber,
                                    header.get(idIndex),
                                    id,
                                    "Identifier '" + id + "' appears multiple times.",
                                    "Deduplicate records or assign unique identifiers.",
                                    "high"
                            ));
                        }
                    }
                }
            }
        }

        Set<String> mappedFields = new HashSet<>(mapping.values());
        for (String field : required) {
            if (!mappedFields.contains(field)) {
                findings.add(new Finding(
                        "completeness",
                        "Missing required schema column",
                        0,
                        null,
                        field,
                        "Required schema field '" + field + "' was not matched to any CSV column.",
                        "Include a column corresponding to '" + field + "' or update the maDMP schema.",
                        "high"
                ));
            }
        }

        for (String col : header) {
            String field = mapping.get(col);
            TypeStats stats = typeStats.get(col);
            if (field == null || stats == null) continue;
            int total = stats.numeric + stats.text;
            if (total >= MIN_VALUES && stats.numeric > 0 && (double) stats.text / total >= TEXT_RATIO) {
                @SuppressWarnings("unchecked")
                Map<String, ValueLocation> colMap =
                        (Map<String, ValueLocation>) valueLocations.get(col);
                for (String numVal : stats.numericSamples) {
                    ValueLocation loc = colMap != null ? colMap.get(numVal) : null;
                    List<Integer> batches = loc != null ? List.copyOf(loc.batches) : List.of(1);
                    for (int b : batches) {
                        findings.add(new Finding(
                                "consistency",
                                "Numeric value in text column",
                                b,
                                col,
                                numVal,
                                "Column '" + col + "' is predominantly text, but contains numeric value '" + numVal + "'.",
                                "Verify whether '" + numVal + "' is a miscoded category or data entry error.",
                                "medium"
                        ));
                    }
                }
            }
        }

        return new ValidationResult(findings, valueLocations);
    }

    private void checkValue(
            List<Finding> out,
            JsonNode rule,
            String field,
            int batch,
            String col,
            String value
    ) {
        String type = rule.path("type").asText("");
        if (type.equals("number") || type.equals("integer")) {
            Double num = parse(value);
            if (num == null || !Double.isFinite(num)) {
                out.add(validity(batch, col, value,
                        "Expected " + type + " for '" + field + "', got '" + value + "'.",
                        "Convert or clean non-numeric values in '" + col + "'."));
                return;
            }
            if (type.equals("integer") && num % 1 != 0) {
                out.add(validity(batch, col, value,
                        "Expected integer for '" + field + "', got decimal '" + value + "'.",
                        "Round or correct decimal values if '" + col + "' requires integers."));
                return;
            }
            if (rule.path("minimum").isNumber() && num < rule.path("minimum").asDouble()) {
                out.add(validity(batch, col, value,
                        "Value " + value + " is below schema minimum " + rule.path("minimum").asText() + ".",
                        "Verify if values below " + rule.path("minimum").asText() + " are sensor/entry errors."));
            }
            if (rule.path("maximum").isNumber() && num > rule.path("maximum").asDouble()) {
                out.add(validity(batch, col, value,
                        "Value " + value + " exceeds schema maximum " + rule.path("maximum").asText() + ".",
                        "Verify if values above " + rule.path("maximum").asText() + " are outliers or unit errors."));
            }
        }

        if (rule.path("enum").isArray()) {
            boolean ok = false;
            for (JsonNode e : rule.path("enum")) {
                if (e.asText().equals(value)) {
                    ok = true;
                    break;
                }
            }
            if (!ok) {
                out.add(validity(batch, col, value,
                        "Value '" + value + "' is not in the allowed enum values for '" + field + "'.",
                        "Standardize '" + value + "' to one of the allowed schema values."));
            }
        }

        if (rule.path("pattern").isString()
                && !Pattern.compile(rule.path("pattern").asText()).matcher(value).find()) {
            out.add(validity(batch, col, value,
                    "Value '" + value + "' does not match required pattern '" + rule.path("pattern").asText() + "'.",
                    "Reformat values in '" + col + "' to match the expected pattern."));
        }

        if (rule.path("minLength").isNumber() && value.length() < rule.path("minLength").asInt()) {
            out.add(validity(batch, col, value,
                    "Value '" + value + "' is shorter than minLength (" + rule.path("minLength").asInt() + ").",
                    "Ensure values meet the minimum length requirement."));
        }

        if (rule.path("maxLength").isNumber() && value.length() > rule.path("maxLength").asInt()) {
            out.add(validity(batch, col, value,
                    "Value '" + value + "' exceeds maxLength (" + rule.path("maxLength").asInt() + ").",
                    "Truncate or review values exceeding the maximum length."));
        }
    }

    private Finding validity(int batch, String col, String value, String why, String recommendation) {
        return new Finding("validity", "Schema constraint violation", batch, col, value, why, recommendation, "high");
    }

    private Double parse(String value) {
        if (!isPureNumber(value)) return null;
        try {
            return Double.parseDouble(value.replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}