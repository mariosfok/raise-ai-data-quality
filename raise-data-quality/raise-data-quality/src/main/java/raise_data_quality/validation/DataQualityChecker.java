package raise_data_quality.validation;

import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.*;
import java.util.regex.Pattern;

@Service
public class DataQualityChecker {

    public record Finding(String dimension, String issue, int row,
                          String column, String value,
                          String explanation, String severity) {}

    public List<Finding> check(List<String> header, List<String> rows,
                               JsonNode payloadSchema, JsonNode columnMatches) {

        // csvColumn -> schemaField (only matched columns)
        Map<String, String> mapping = new HashMap<>();
        for (JsonNode m : columnMatches.path("matches")) {
            if (m.path("matched").asBoolean(false)) {
                mapping.put(m.path("csvColumn").asText(), m.path("schemaField").asText());
            }
        }

        Set<String> required = new HashSet<>();
        for (JsonNode r : payloadSchema.path("required")) {
            required.add(r.asText());
        }

        List<Finding> findings = new ArrayList<>();

        for (int r = 0; r < rows.size(); r++) {
            String[] cells = rows.get(r).split(",", -1);
            int rowNo = r + 1;

            for (int c = 0; c < header.size(); c++) {
                String col = header.get(c);
                String field = mapping.get(col);
                if (field == null) continue;               // no schema rule for this column

                JsonNode rule = payloadSchema.path("properties").path(field);
                String value = c < cells.length ? cells[c].trim() : "";

                // completeness: required field is empty
                if (value.isEmpty()) {
                    if (required.contains(field)) {
                        findings.add(new Finding("completeness", "Missing value", rowNo, col, null,
                                "Required field '" + field + "' is empty.", "high"));
                    }
                    continue;
                }

                checkValue(findings, rule, field, rowNo, col, value);
            }
        }
        checkUniqueness(findings, header, rows);
        return findings;
    }

    private void checkValue(List<Finding> out, JsonNode rule, String field,
                            int row, String col, String value) {
        String type = rule.path("type").asText("");

        // type
        if (type.equals("number") || type.equals("integer")) {
            Double num = parse(value);
            if (num == null) {
                out.add(validity(row, col, value, "Expected " + type + " for '" + field + "'."));
                return;
            }
            if (type.equals("integer") && num % 1 != 0) {
                out.add(validity(row, col, value, "Expected integer for '" + field + "'."));
                return;
            }
            if (rule.path("minimum").isNumber() && num < rule.path("minimum").asDouble()) {
                out.add(validity(row, col, value, "Below minimum " + rule.path("minimum").asText() + "."));
            }
            if (rule.path("maximum").isNumber() && num > rule.path("maximum").asDouble()) {
                out.add(validity(row, col, value, "Above maximum " + rule.path("maximum").asText() + "."));
            }
        }

        // enum
        if (rule.path("enum").isArray()) {
            boolean ok = false;
            for (JsonNode e : rule.path("enum")) {
                if (e.asText().equals(value)) { ok = true; break; }
            }
            if (!ok) {
                out.add(validity(row, col, value, "Value is not in the allowed list for '" + field + "'."));
            }
        }

        // pattern
        if (rule.path("pattern").isString()
                && !Pattern.compile(rule.path("pattern").asText()).matcher(value).find()) {
            out.add(validity(row, col, value, "Value does not match the required pattern."));
        }

        // string length
        if (rule.path("minLength").isNumber() && value.length() < rule.path("minLength").asInt()) {
            out.add(validity(row, col, value, "Shorter than minLength."));
        }
        if (rule.path("maxLength").isNumber() && value.length() > rule.path("maxLength").asInt()) {
            out.add(validity(row, col, value, "Longer than maxLength."));
        }
    }

    private Finding validity(int row, String col, String value, String why) {
        return new Finding("validity", "Schema violation", row, col, value, why, "high");
    }

    private Double parse(String s) {
        try { return Double.parseDouble(s); }
        catch (NumberFormatException e) { return null; }
    }

    private void checkUniqueness(
            List<Finding> findings,
            List<String> header,
            List<String> rows) {

        // Temporary rule: the Id column must contain unique values.
        int idIndex = -1;

        for (int i = 0; i < header.size(); i++) {
            if (header.get(i).equalsIgnoreCase("Id")) {
                idIndex = i;
                break;
            }
        }

        // If there is no Id column, there is nothing to check.
        if (idIndex == -1) {
            return;
        }

        Set<String> seenIds = new HashSet<>();

        for (int r = 0; r < rows.size(); r++) {
            String[] cells = rows.get(r).split(",", -1);

            if (idIndex >= cells.length) {
                continue;
            }

            String id = cells[idIndex].trim();

            // Ignore empty IDs; completeness handles missing values separately.
            if (id.isEmpty()) {
                continue;
            }

            if (!seenIds.add(id)) {
                findings.add(new Finding(
                        "uniqueness",
                        "Duplicate ID",
                        r + 1,
                        header.get(idIndex),
                        id,
                        "ID '" + id + "' has already appeared in an earlier row.",
                        "high"
                ));
            }
        }
    }
}