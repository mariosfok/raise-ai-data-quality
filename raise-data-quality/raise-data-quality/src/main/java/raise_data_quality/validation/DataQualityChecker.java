package raise_data_quality.validation;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class DataQualityChecker {

    public record Finding(

            String dimension,
            String issue,
            int row,
            String column,
            String value,
            String explanation,
            String severity
    ) {}
    private static final Pattern NUMERIC =
            Pattern.compile("[-+]?\\d+([.,]\\d+)?([eE][-+]?\\d+)?");

    private boolean isPureNumber(String s) {
        return NUMERIC.matcher(s).matches();
    }

    public List<Finding> check(
            String csvContent,
            JsonNode payloadSchema,
            JsonNode columnMatches
    ) throws IOException {

        List<Finding> findings = new ArrayList<>();

        try (CSVParser parser = CSVFormat.RFC4180.parse(
                new StringReader(csvContent))) {

            Iterator<CSVRecord> iterator = parser.iterator();

            if (!iterator.hasNext()) {
                return findings;
            }

            CSVRecord headerRecord = iterator.next();
            List<String> header = headerRecord.toList();

            // CSV column -> schema field
            Map<String, String> mapping = new HashMap<>();

            for (JsonNode m : columnMatches.path("columns")) {
                if (m.path("matched").asBoolean(false)) {
                    mapping.put(
                            m.path("column").asText(),
                            m.path("schemaField").asText()
                    );
                }
            }

            Set<String> required = new HashSet<>();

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

            List<CSVRecord> records = new ArrayList<>();
            while (iterator.hasNext()) {
                CSVRecord record = iterator.next();
                records.add(record);

                // Record numbers start at 1 for the first data row.
                int rowNo = (int) record.getRecordNumber();

                // Completeness and validity
                for (int c = 0; c < header.size(); c++) {
                    String col = header.get(c);
                    String field = mapping.get(col);

                    if (field == null) {
                        continue;
                    }

                    JsonNode rule = payloadSchema
                            .path("properties")
                            .path(field);

                    String value = c < record.size()
                            ? record.get(c).trim()
                            : "";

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

                    checkValue(
                            findings, rule, field,
                            rowNo, col, value
                    );
                }

                // Uniqueness
                if (idIndex >= 0 && idIndex < record.size()) {
                    String id = record.get(idIndex).trim();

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
            // Dataset-level: required schema fields that no CSV column was matched to
            Set<String> mappedFields = new HashSet<>(mapping.values());

            for (String field : required) {
                if (!mappedFields.contains(field)) {
                    findings.add(new Finding(
                            "completeness",
                            "Required field has no column",
                            0,          // 0 = dataset-level finding, not tied to a row
                            null,
                            null,
                            "Required field '" + field + "' of the schema was not matched to any "
                                    + "CSV column, so it could not be validated.",
                            "high"
                    ));
                }
            }
            checkTypeConsistency(findings, header, records, mapping, payloadSchema);


        }

        return findings;
    }
    private void checkTypeConsistency(
            List<Finding> out,
            List<String> header,
            List<CSVRecord> records,
            Map<String, String> mapping,
            JsonNode payloadSchema
    ) {
        final int MIN_VALUES = 3;
        final double TEXT_RATIO = 0.75;

        for (int c = 0; c < header.size(); c++) {
            String col = header.get(c);
            String field = mapping.get(col);
            if (field == null) continue;

            JsonNode rule = payloadSchema.path("properties").path(field);
            if (!rule.path("type").asText("").equals("string")) continue;
            if (rule.has("pattern") || rule.has("enum")) continue;

            int numeric = 0, text = 0;
            for (CSVRecord rec : records) {
                String v = c < rec.size() ? rec.get(c).trim() : "";
                if (v.isEmpty()) continue;
                if (isPureNumber(v)) numeric++; else text++;
            }

            int total = numeric + text;
            if (total < MIN_VALUES || numeric == 0) continue;
            if ((double) text / total < TEXT_RATIO) continue;

            for (CSVRecord rec : records) {
                String v = c < rec.size() ? rec.get(c).trim() : "";
                if (!v.isEmpty() && isPureNumber(v)) {
                    out.add(new Finding(
                            "consistency",
                            "Numeric value in text column",
                            (int) rec.getRecordNumber(),
                            col,
                            v,
                            "Column '" + col + "' ('" + field
                                    + "') is mostly text, but this value is purely numeric.",
                            "medium"
                    ));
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
                        row, col, value,
                        "Expected " + type + " for '" + field + "'."
                ));
                return;
            }

            if (type.equals("integer") && num % 1 != 0) {
                out.add(validity(
                        row, col, value,
                        "Expected integer for '" + field + "'."
                ));
                return;
            }

            if (rule.path("minimum").isNumber()
                    && num < rule.path("minimum").asDouble()) {
                out.add(validity(
                        row, col, value,
                        "Below minimum "
                                + rule.path("minimum").asText() + "."
                ));
            }

            if (rule.path("maximum").isNumber()
                    && num > rule.path("maximum").asDouble()) {
                out.add(validity(
                        row, col, value,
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
                        row, col, value,
                        "Value is not in the allowed list for '"
                                + field + "'."
                ));
            }
        }

        if (rule.path("pattern").isString()
                && !Pattern.compile(rule.path("pattern").asText())
                .matcher(value).find()) {
            out.add(validity(
                    row, col, value,
                    "Value does not match the required pattern."
            ));
        }

        if (rule.path("minLength").isNumber()
                && value.length() < rule.path("minLength").asInt()) {
            out.add(validity(
                    row, col, value,
                    "Shorter than minLength."
            ));
        }

        if (rule.path("maxLength").isNumber()
                && value.length() > rule.path("maxLength").asInt()) {
            out.add(validity(
                    row, col, value,
                    "Longer than maxLength."
            ));
        }
    }

    private Finding validity(
            int row, String col, String value, String why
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

    private Double parse(String s) {
        if (!isPureNumber(s)) return null;
        return Double.parseDouble(s.replace(',', '.'));
    }
}