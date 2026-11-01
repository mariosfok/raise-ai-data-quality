package raise_data_quality.service.schema;

import org.springframework.stereotype.Service;
import raise_data_quality.quality.CsvTable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Turns the fields suggested by the AI into a JSON Schema and keeps only
 * the rules that the data supports. Every change is reported, so the user
 * sees what Java removed or corrected before confirming the schema.
 */
@Service
public class SchemaValidationService {

    // a rule is kept only if at least this share of the non-empty values satisfies it
    private static final double MIN_SHARE = 0.8;
    private static final int MAX_ENUM_SIZE = 30;

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT));

    public record FieldRationale(String column, String rationale) {}

    public record Checked(ObjectNode schema, List<FieldRationale> rationales, List<String> adjustments) {}

    private final ObjectMapper objectMapper;

    public SchemaValidationService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Checked check(JsonNode aiFields, CsvTable table) {

        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        ArrayNode required = schema.putArray("required");

        List<FieldRationale> rationales = new ArrayList<>();
        List<String> adjustments = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (JsonNode f : aiFields) {

            String column = f.path("column").asString("");
            int index = table.header().indexOf(column);

            if (index < 0) {
                adjustments.add("Dropped field '" + column + "': the CSV has no such column.");
                continue;
            }
            if (!seen.add(column)) {
                adjustments.add("Dropped a second suggestion for column '" + column + "'.");
                continue;
            }

            List<String> values = table.column(index).stream()
                    .filter(v -> !v.isBlank())
                    .toList();

            ObjectNode rule = properties.putObject(column);

            String type = checkType(column, f.path("type").asString("string"), values, adjustments);
            rule.put("type", type);

            String description = f.path("description").asString("");
            if (!description.isBlank()) {
                rule.put("description", description);
            }

            if (type.equals("string")) {
                if ("date".equals(f.path("format").asString(""))) {
                    checkDateFormat(column, values, rule, adjustments);
                }
                checkEnum(column, f.path("enum"), values, rule, adjustments);
                checkPattern(column, f.path("pattern"), values, rule, adjustments);
            } else {
                checkRange(column, f.path("minimum"), f.path("maximum"), values, rule, adjustments);
            }

            if (f.path("required").asBoolean(false)) {
                required.add(column);
            }

            rationales.add(new FieldRationale(column, f.path("rationale").asString("")));
        }

        for (String column : table.header()) {
            if (!seen.contains(column)) {
                adjustments.add("The AI suggested nothing for column '" + column
                        + "'; it is left out of the schema and gets only generic checks.");
            }
        }

        if (properties.isEmpty()) {
            throw new IllegalStateException("No usable field was left after checking the AI suggestion.");
        }

        return new Checked(schema, rationales, adjustments);
    }

    // ---------- type ----------

    private String checkType(String column, String type, List<String> values, List<String> adjustments) {

        if (!type.equals("integer") && !type.equals("number")) {
            return "string";
        }
        if (values.isEmpty()) {
            adjustments.add("'" + column + "': the column is empty, type set to string.");
            return "string";
        }

        List<Double> numbers = values.stream()
                .map(CsvTable::toNumber)
                .filter(Objects::nonNull)
                .toList();

        if (numbers.size() < values.size() * MIN_SHARE) {
            adjustments.add("'" + column + "': the AI said " + type + ", but only "
                    + percent(numbers.size(), values.size()) + " of the values are numbers. Type set to string.");
            return "string";
        }

        if (type.equals("integer")) {
            long whole = numbers.stream().filter(x -> x % 1 == 0).count();
            if (whole < numbers.size() * MIN_SHARE) {
                adjustments.add("'" + column + "': the AI said integer, but many values have decimals. "
                        + "Type set to number.");
                return "number";
            }
        }
        return type;
    }

    // ---------- string rules ----------

    private void checkEnum(String column, JsonNode enumNode, List<String> values,
                           ObjectNode rule, List<String> adjustments) {

        Set<String> allowed = new LinkedHashSet<>();
        for (JsonNode v : enumNode) {
            String text = v.asString("").trim();
            if (!text.isEmpty()) {
                allowed.add(text);
            }
        }
        if (allowed.isEmpty()) {
            return;
        }
        if (allowed.size() > MAX_ENUM_SIZE) {
            adjustments.add("'" + column + "': enum with " + allowed.size() + " values dropped (too many).");
            return;
        }

        // the AI may not add labels that never occur in the data
        Set<String> present = new HashSet<>(values);
        List<String> invented = allowed.stream().filter(v -> !present.contains(v)).toList();
        if (!invented.isEmpty()) {
            allowed.removeAll(invented);
            adjustments.add("'" + column + "': removed enum values that do not occur in the data: " + invented);
        }
        if (allowed.isEmpty()) {
            return;
        }

        long covered = values.stream().filter(allowed::contains).count();
        if (covered < values.size() * MIN_SHARE) {
            adjustments.add("'" + column + "': enum dropped, it covers only "
                    + percent(covered, values.size()) + " of the values.");
            return;
        }

        ArrayNode array = rule.putArray("enum");
        allowed.forEach(array::add);
    }

    private void checkPattern(String column, JsonNode patternNode, List<String> values,
                              ObjectNode rule, List<String> adjustments) {

        String text = patternNode.isString() ? patternNode.asString("").trim() : "";
        if (text.isEmpty()) {
            return;
        }

        // QualityChecker uses find(), so an unanchored pattern would match almost anything
        if (!text.startsWith("^")) {
            text = "^(?:" + text + ")$";
        }

        Pattern pattern;
        try {
            pattern = Pattern.compile(text);
        } catch (PatternSyntaxException e) {
            adjustments.add("'" + column + "': pattern dropped, it is not a valid regular expression.");
            return;
        }

        long matches = values.stream().filter(v -> pattern.matcher(v).find()).count();
        if (matches < values.size() * MIN_SHARE) {
            adjustments.add("'" + column + "': pattern dropped, it matches only "
                    + percent(matches, values.size()) + " of the values.");
            return;
        }
        rule.put("pattern", text);
    }

    private void checkDateFormat(String column, List<String> values,
                                 ObjectNode rule, List<String> adjustments) {

        long dates = values.stream().filter(this::isDate).count();
        if (values.isEmpty() || dates < values.size() * MIN_SHARE) {
            adjustments.add("'" + column + "': format date dropped, only "
                    + percent(dates, values.size()) + " of the values are dates.");
            return;
        }
        rule.put("format", "date");
    }

    // ---------- number rules ----------

    private void checkRange(String column, JsonNode minNode, JsonNode maxNode, List<String> values,
                            ObjectNode rule, List<String> adjustments) {

        Double min = minNode.isNumber() ? minNode.asDouble() : null;
        Double max = maxNode.isNumber() ? maxNode.asDouble() : null;

        if (min != null && max != null && min > max) {
            adjustments.add("'" + column + "': minimum is larger than maximum, both dropped.");
            return;
        }

        List<Double> numbers = values.stream()
                .map(CsvTable::toNumber)
                .filter(Objects::nonNull)
                .toList();

        if (min != null) {
            final double low = min;
            long below = numbers.stream().filter(x -> x < low).count();
            if (below > numbers.size() * (1 - MIN_SHARE)) {
                adjustments.add("'" + column + "': minimum " + low + " dropped, "
                        + percent(below, numbers.size()) + " of the values are below it.");
            } else {
                rule.put("minimum", low);
            }
        }
        if (max != null) {
            final double high = max;
            long above = numbers.stream().filter(x -> x > high).count();
            if (above > numbers.size() * (1 - MIN_SHARE)) {
                adjustments.add("'" + column + "': maximum " + high + " dropped, "
                        + percent(above, numbers.size()) + " of the values are above it.");
            } else {
                rule.put("maximum", high);
            }
        }
    }

    // ---------- helpers ----------

    private boolean isDate(String text) {
        String day = text.length() > 10 ? text.substring(0, 10) : text;
        for (DateTimeFormatter format : DATE_FORMATS) {
            try {
                LocalDate.parse(day, format);
                return true;
            } catch (DateTimeParseException ignored) {
                // try the next format
            }
        }
        return false;
    }

    private String percent(long part, long total) {
        return total == 0 ? "0%" : Math.round(100.0 * part / total) + "%";
    }
}