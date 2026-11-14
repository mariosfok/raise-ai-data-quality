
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

    private static final int BATCH_SIZE = 1000;
    private static final int MIN_VALUES = 3;
    private static final double TEXT_RATIO = 0.75;

    public record Finding(
            String dimension,
            String issue,
            int row,
            String column,
            String value,
            String explanation,
            String severity
    ) {}

    private static class TypeStats {
        int numeric;
        int text;
    }

    private static final Pattern NUMERIC =
            Pattern.compile("[-+]?\\d+([.,]\\d+)?([eE][-+]?\\d+)?");

    private boolean isPureNumber(String value) {
        return NUMERIC.matcher(value).matches();
    }

    public List<Finding> check(
            CsvInputSupplier csvSupplier,
            JsonNode payloadSchema,
            JsonNode columnMatches
    ) throws IOException {

        List<Finding> findings = new ArrayList<>();

        Map<String, TypeStats> typeStats = new HashMap<>();

        List<String> header;
        Map<String, String> mapping = new HashMap<>();
        Set<String> required = new HashSet<>();

        // Read the CSV header and prepare schema mapping.
        try (CsvBatchReader reader =
                     new CsvBatchReader(csvSupplier.open())) {

            header = reader.getHeaders();

            // CSV column -> schema field
            for (JsonNode m : columnMatches.path("columns")) {
                if (m.path("matched").asBoolean(false)) {
                    mapping.put(
                            m.path("column").asText(),
                            m.path("schemaField").asText()
                    );
                }
            }

            // Required schema fields
            for (JsonNode r : payloadSchema.path("required")) {
                required.add(r.asText());
            }

            // Temporary uniqueness rule: Id must be unique.
            int idIndex = -1;

            for (int i = 0; i < header.size(); i++) {
                if (header.get(i).equalsIgnoreCase("Id")) {
                    idIndex = i;
                    break;
                }
            }

            Set<String> seenIds = new HashSet<>();

            // First pass: process rows in batches.
            List<CsvRow> batch;

            while (!(batch = reader.readBatch(BATCH_SIZE)).isEmpty()) {

                for (CsvRow record : batch) {

                    int rowNo = Math.toIntExact(record.rowNumber());

                    // Structural validation
                    if (!record.consistent()) {

                        findings.add(new Finding(
                                "consistency",
                                "Malformed CSV record",
                                rowNo,
                                null,
                                record.actualColumnCount() + "/" + record.expectedColumnCount(),
                                "Expected " + record.expectedColumnCount()
                                        + " columns but found " + record.actualColumnCount() + ".",
                                "high"
                        ));

                        continue;
                    }

                    // Completeness, validity and type statistics.
                    for (int c = 0; c < header.size(); c++) {

                        String col = header.get(c);
                        String field = mapping.get(col);

                        if (field == null) {
                            continue;
                        }

                        JsonNode rule = payloadSchema
                                .path("properties")
                                .path(field);

                        String value = c < record.values().size()
                                ? record.values().get(c).trim()
                                : "";

                        // Collect statistics for text columns.
                        if (rule.path("type").asText("").equals("string")
                                && !rule.has("pattern")
                                && !rule.has("enum")
                                && !value.isEmpty()) {

                            TypeStats stats = typeStats.computeIfAbsent(
                                    col,
                                    key -> new TypeStats()
                            );

                            if (isPureNumber(value)) {
                                stats.numeric++;
                            } else {
                                stats.text++;
                            }
                        }

                        // Completeness
                        if (value.isEmpty()) {

                            if (required.contains(field)) {
                                findings.add(new Finding(
                                        "completeness",
                                        "Missing value",
                                        rowNo,
                                        col,
                                        null,
                                        "Required field '" + field + "' is empty.",
                                        "high"
                                ));
                            }

                            continue;
                        }

                        // Validity
                        checkValue(
                                findings,
                                rule,
                                field,
                                rowNo,
                                col,
                                value
                        );
                    }

                    // Uniqueness
                    if (idIndex >= 0
                            && idIndex < record.values().size()) {

                        String id = record.values()
                                .get(idIndex)
                                .trim();

                        if (!id.isEmpty() && !seenIds.add(id)) {

                            findings.add(new Finding(
                                    "uniqueness",
                                    "Duplicate ID",
                                    rowNo,
                                    header.get(idIndex),
                                    id,
                                    "ID '" + id
                                            + "' has already appeared in an earlier row.",
                                    "high"
                            ));
                        }
                    }
                }
            }
        }

        // Dataset-level: required fields without a matched CSV column.
        Set<String> mappedFields = new HashSet<>(mapping.values());

        for (String field : required) {

            if (!mappedFields.contains(field)) {

                findings.add(new Finding(
                        "completeness",
                        "Required field has no column",
                        0,
                        null,
                        null,
                        "Required field '" + field
                                + "' of the schema was not matched to any "
                                + "CSV column, so it could not be validated.",
                        "high"
                ));
            }
        }

        // Second pass: identify numeric values in mostly-text columns.
        checkTypeConsistency(
                findings,
                csvSupplier,
                header,
                mapping,
                typeStats
        );

        return findings;
    }

    private void checkTypeConsistency(
            List<Finding> out,
            CsvInputSupplier csvSupplier,
            List<String> header,
            Map<String, String> mapping,
            Map<String, TypeStats> typeStats
    ) throws IOException {

        Set<String> columnsToCheck = new HashSet<>();

        // Identify mostly-text columns.
        for (String col : header) {

            String field = mapping.get(col);
            TypeStats stats = typeStats.get(col);

            if (field == null || stats == null) {
                continue;
            }

            int total = stats.numeric + stats.text;

            if (total < MIN_VALUES || stats.numeric == 0) {
                continue;
            }

            if ((double) stats.text / total >= TEXT_RATIO) {
                columnsToCheck.add(col);
            }
        }

        if (columnsToCheck.isEmpty()) {
            return;
        }

        // Second pass: find numeric values in those columns.
        try (CsvBatchReader reader =
                     new CsvBatchReader(csvSupplier.open())) {

            List<CsvRow> batch;

            while (!(batch = reader.readBatch(BATCH_SIZE)).isEmpty()) {

                for (CsvRow record : batch) {

                    int rowNo = Math.toIntExact(record.rowNumber());

                    if (!record.consistent()) {
                        continue;
                    }

                    for (String col : columnsToCheck) {

                        int columnIndex = header.indexOf(col);

                        if (columnIndex < 0
                                || columnIndex >= record.values().size()) {
                            continue;
                        }

                        String value = record.values()
                                .get(columnIndex)
                                .trim();

                        if (value.isEmpty() || !isPureNumber(value)) {
                            continue;
                        }

                        String field = mapping.get(col);

                        out.add(new Finding(
                                "consistency",
                                "Numeric value in text column",
                                rowNo,
                                col,
                                value,
                                "Column '" + col + "' ('" + field
                                        + "') is mostly text, but this value is purely numeric.",
                                "medium"
                        ));
                    }
                }
            }
        }
    }

    private void checkValue(
            List<Finding> out,
            JsonNode rule,
            String field,
            int row,
            String col,
            String value
    ) {

        String type = rule.path("type").asText("");

        if (type.equals("number") || type.equals("integer")) {

            Double num = parse(value);

            if (num == null || !Double.isFinite(num)) {

                out.add(validity(
                        row,
                        col,
                        value,
                        "Expected " + type + " for '" + field + "'."
                ));

                return;
            }

            if (type.equals("integer") && num % 1 != 0) {

                out.add(validity(
                        row,
                        col,
                        value,
                        "Expected integer for '" + field + "'."
                ));

                return;
            }

            if (rule.path("minimum").isNumber()
                    && num < rule.path("minimum").asDouble()) {

                out.add(validity(
                        row,
                        col,
                        value,
                        "Below minimum "
                                + rule.path("minimum").asText() + "."
                ));
            }

            if (rule.path("maximum").isNumber()
                    && num > rule.path("maximum").asDouble()) {

                out.add(validity(
                        row,
                        col,
                        value,
                        "Above maximum "
                                + rule.path("maximum").asText() + "."
                ));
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

                out.add(validity(
                        row,
                        col,
                        value,
                        "Value is not in the allowed list for '"
                                + field + "'."
                ));
            }
        }

        if (rule.path("pattern").isString()
                && !Pattern.compile(rule.path("pattern").asText())
                .matcher(value).find()) {

            out.add(validity(
                    row,
                    col,
                    value,
                    "Value does not match the required pattern."
            ));
        }

        if (rule.path("minLength").isNumber()
                && value.length() < rule.path("minLength").asInt()) {

            out.add(validity(
                    row,
                    col,
                    value,
                    "Shorter than minLength."
            ));
        }

        if (rule.path("maxLength").isNumber()
                && value.length() > rule.path("maxLength").asInt()) {

            out.add(validity(
                    row,
                    col,
                    value,
                    "Longer than maxLength."
            ));
        }
    }

    private Finding validity(
            int row,
            String col,
            String value,
            String why
    ) {

        return new Finding(
                "validity",
                "Schema violation",
                row,
                col,
                value,
                why,
                "high"
        );
    }

    private Double parse(String value) {

        if (!isPureNumber(value)) {
            return null;
        }

        try {
            return Double.parseDouble(value.replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
