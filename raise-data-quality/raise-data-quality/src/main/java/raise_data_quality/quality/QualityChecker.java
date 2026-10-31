package raise_data_quality.quality;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

@Component
public class QualityChecker {

    public record ColumnInfo(String name, String role, String field, double confidence) {}

    public record Result(List<Finding> findings, Map<String, Double> scores, Map<String, String> roles) {}

    public static final List<String> DIMENSIONS =
            List.of("completeness", "validity", "uniqueness", "consistency", "timeliness");

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT));

    public Result check(CsvTable table, JsonNode schema, List<ColumnInfo> infos) {
        List<Finding> findings = new ArrayList<>();
        Map<String, Set<String>> checked = new HashMap<>();
        Map<String, String> roles = new LinkedHashMap<>();

        Map<String, ColumnInfo> infoByName = new HashMap<>();
        for (ColumnInfo info : infos) {
            infoByName.put(info.name(), info);
        }

        Set<String> required = new HashSet<>();
        for (JsonNode r : schema.path("required")) {
            required.add(r.asText());
        }

        Set<String> usedFields = new HashSet<>();
        List<Integer> identifiers = new ArrayList<>();

        for (int c = 0; c < table.header().size(); c++) {
            String name = table.header().get(c);
            List<String> values = table.column(c);
            ColumnInfo info = infoByName.get(name);

            String field = info == null ? null : info.field();
            JsonNode rule = field == null ? null : schema.path("properties").path(field);
            if (field != null) {
                usedFields.add(field);
            }

            String role = verifyRole(info == null ? "text" : info.role(), values);
            roles.put(name, role);

            mark(checked, "completeness", name);
            checkEmpty(findings, name, values, field != null && required.contains(field));

            boolean schemaNumber = false;
            if (rule != null) {
                mark(checked, "validity", name);
                checkSchema(findings, name, values, rule);
                schemaNumber = isNumberType(rule);
            }
            boolean hasEnum = rule != null && rule.path("enum").isArray();

            switch (role) {
                case "identifier" -> {
                    identifiers.add(c);

                    mark(checked, "uniqueness", name);
                    checkDuplicates(findings, name, values);
                }
                case "measurement" -> {
                    mark(checked, "validity", name);
                    checkMeasurement(findings, name, values, schemaNumber);
                }
                case "category" -> {
                    // an enum from the maDMP already says which values are allowed
                    if (!hasEnum) {
                        mark(checked, "consistency", name);
                        checkCategory(findings, name, values);
                    }
                }
                case "date" -> {
                    mark(checked, "validity", name);
                    mark(checked, "timeliness", name);
                    checkDates(findings, name, values);
                }
                default -> { }
            }
        }

        // fields that the maDMP requires but that have no column
        for (String field : required) {
            if (!usedFields.contains(field)) {
                findings.add(Finding.of("completeness", "Required field has no column", 0, null, null,
                        "The maDMP requires '" + field + "' but no column was matched to it.",
                        "high", "maDMP"));
            }
        }

        for (String column : table.header()) {
            mark(checked, "uniqueness", column);
        }

        checkDuplicateRows(findings, table, identifiers);
        List<Finding> unique = dedupe(findings);
        unique.sort(Comparator.comparingInt(Finding::row));
        return new Result(unique, scores(unique, table, checked), roles);
    }

// ---------- checks without maDMP ----------

    public Result checkWithoutSchema(CsvTable table) {

        List<Finding> findings = new ArrayList<>();
        Map<String, Set<String>> checked = new HashMap<>();
        Map<String, String> roles = new LinkedHashMap<>();

        List<Integer> identifiers = new ArrayList<>();

        for (int c = 0; c < table.header().size(); c++) {

            String name = table.header().get(c);
            List<String> values = table.column(c);

            // Infer the column's role from its name and values.
            String role = inferRoleWithoutSchema(name, values);
            roles.put(name, role);

            // Every column can be checked for missing values.
            mark(checked, "completeness", name);
            checkEmpty(findings, name, values, false);

            switch (role) {

                case "identifier" -> {
                    identifiers.add(c);
                    mark(checked, "uniqueness", name);
                    checkDuplicates(findings, name, values);
                }

                case "measurement" -> {
                    mark(checked, "validity", name);
                    checkMeasurement(findings, name, values, false);
                }

                case "category" -> {
                    mark(checked, "consistency", name);
                    checkCategory(findings, name, values);
                }

                case "date" -> {
                    mark(checked, "validity", name);
                    mark(checked, "timeliness", name);
                    checkDates(findings, name, values);
                }

                default -> {
                    // No reliable rule inferred for this column.
                }
            }
        }

        // Check whether complete records are duplicated.
        for (String column : table.header()) {
            mark(checked, "uniqueness", column);
        }

        checkDuplicateRows(findings, table, identifiers);

        List<Finding> unique = dedupe(findings);
        unique.sort(Comparator.comparingInt(Finding::row));

        return new Result(unique, scores(unique, table, checked), roles);
    }


    // Infer a conservative role without using maDMP or AI.
    private String inferRoleWithoutSchema(
            String columnName,
            List<String> values) {

        String name = columnName.toLowerCase(Locale.ROOT);

        // Recognize likely identifier columns.
        if (name.equals("id")
                || name.endsWith("_id")
                || columnName.endsWith("Id")
                || name.contains("identifier")
                || name.contains("uuid")) {
            return "identifier";
        }

        int filled = 0;
        int numbers = 0;
        int dates = 0;

        Set<String> distinct = new HashSet<>();

        for (String value : values) {

            if (value.isBlank()) {
                continue;
            }

            filled++;
            distinct.add(value);

            if (CsvTable.toNumber(value) != null) {
                numbers++;
            } else if (toDate(value) != null) {
                dates++;
            }
        }

        if (filled == 0) {
            return "text";
        }

        // A column is considered a measurement if at least 80%
        // of its non-empty values are numeric.
        if (numbers >= Math.ceil(filled * 0.8)) {
            return "measurement";
        }

        // Date columns follow the same 80% rule.
        if (dates >= Math.ceil(filled * 0.8)) {
            return "date";
        }

        // Low-cardinality text columns are possible categories.
        if (distinct.size() <= Math.max(5, filled / 2)) {
            return "category";
        }

        return "text";
    }


    // The AI suggests a role, here we only keep it if the data agrees.
    private String verifyRole(String role, List<String> values) {
        int filled = 0;
        int numbers = 0;
        int dates = 0;
        Set<String> distinct = new HashSet<>();

        for (String v : values) {
            if (v.isEmpty()) {
                continue;
            }
            filled++;
            distinct.add(v);
            if (CsvTable.toNumber(v) != null) {
                numbers++;
            } else if (toDate(v) != null) {
                dates++;
            }
        }
        if (filled == 0) {
            return "text";
        }

        boolean ok = switch (role) {
            case "identifier" -> distinct.size() >= filled * 0.7;
            case "measurement" -> numbers >= filled * 0.8;
            case "date" -> dates >= filled * 0.8;
            case "category" -> distinct.size() <= Math.max(3, filled / 2);
            default -> false;
        };
        return ok ? role : "text";
    }

    // ---------- completeness ----------

    private void checkEmpty(List<Finding> out, String column, List<String> values, boolean required) {
        for (int i = 0; i < values.size(); i++) {
            if (values.get(i).isEmpty()) {
                out.add(Finding.of("completeness", "Missing value", i + 1, column, null,
                        required ? "The maDMP marks this field as required." : "The cell is empty.",
                        required ? "high" : "low",
                        required ? "maDMP" : "data"));
            }
        }
    }

    // ---------- validity ----------

    // rules that are written in the maDMP payload schema
    private void checkSchema(List<Finding> out, String column, List<String> values, JsonNode rule) {
        String type = typeOf(rule);
        boolean number = type.equals("number") || type.equals("integer");

        Pattern pattern = null;
        if (rule.path("pattern").isString()) {
            try {
                pattern = Pattern.compile(rule.path("pattern").asText());
            } catch (PatternSyntaxException e) {
                // a broken pattern in the maDMP is ignored
            }
        }

        List<String> allowed = new ArrayList<>();
        for (JsonNode v : rule.path("enum")) {
            allowed.add(v.asText());
        }

        for (int i = 0; i < values.size(); i++) {
            String v = values.get(i);
            if (v.isEmpty()) {
                continue;
            }
            int row = i + 1;

            if (number) {
                Double x = CsvTable.toNumber(v);
                if (x == null) {
                    out.add(Finding.of("validity", "Not a number", row, column, v,
                            "The maDMP expects a " + type + ".", "high", "maDMP"));
                    continue;
                }
                if (type.equals("integer") && x % 1 != 0) {
                    out.add(Finding.of("validity", "Not an integer", row, column, v,
                            "The maDMP expects an integer.", "high", "maDMP"));
                }
                if (rule.path("minimum").isNumber() && x < rule.path("minimum").asDouble()) {
                    out.add(Finding.of("validity", "Below minimum", row, column, v,
                            "The maDMP sets a minimum of " + rule.path("minimum").asText() + ".",
                            "high", "maDMP"));
                }
                if (rule.path("maximum").isNumber() && x > rule.path("maximum").asDouble()) {
                    out.add(Finding.of("validity", "Above maximum", row, column, v,
                            "The maDMP sets a maximum of " + rule.path("maximum").asText() + ".",
                            "high", "maDMP"));
                }
            }
            if (!allowed.isEmpty() && !allowed.contains(v)) {
                out.add(Finding.of("validity", "Not an allowed value", row, column, v,
                        "The maDMP only allows " + allowed + ".", "high", "maDMP"));
            }
            if (pattern != null && !pattern.matcher(v).find()) {
                out.add(Finding.of("validity", "Wrong format", row, column, v,
                        "The value does not match the pattern from the maDMP.", "high", "maDMP"));
            }
        }
    }

    // numeric columns: text where a number should be, and values far away from the rest
    private void checkMeasurement(List<Finding> out, String column, List<String> values, boolean schemaNumber) {
        List<Double> numbers = new ArrayList<>();

        for (int i = 0; i < values.size(); i++) {
            String v = values.get(i);
            if (v.isEmpty()) {
                continue;
            }
            Double x = CsvTable.toNumber(v);
            if (x != null) {
                numbers.add(x);
            } else if (!schemaNumber) {
                // when the maDMP says "number" this was already reported
                out.add(Finding.of("validity", "Not a number", i + 1, column, v,
                        "Most values in this column are numbers, this one is not.", "high", "data"));
            }
        }

        // too few values to say what is normal
        if (numbers.size() < 10) {
            return;
        }

        List<Double> sorted = new ArrayList<>(numbers);
        Collections.sort(sorted);
        double q1 = sorted.get(sorted.size() / 4);
        double q3 = sorted.get(sorted.size() * 3 / 4);
        double iqr = q3 - q1;
        if (iqr == 0) {
            return;
        }
        double low = q1 - 3 * iqr;
        double high = q3 + 3 * iqr;

        for (int i = 0; i < values.size(); i++) {
            if (values.get(i).isEmpty()) {
                continue;
            }
            Double x = CsvTable.toNumber(values.get(i));
            if (x != null && (x < low || x > high)) {
                out.add(Finding.of("validity", "Outlier", i + 1, column, values.get(i),
                        "Far outside the usual range of this column (" + q1 + " to " + q3 + ").",
                        "low", "data"));
            }
        }
    }

    // ---------- uniqueness ----------

    private void checkDuplicates(List<Finding> out, String column, List<String> values) {
        Map<String, Integer> firstRow = new HashMap<>();
        for (int i = 0; i < values.size(); i++) {
            String v = values.get(i);
            if (v.isEmpty()) {
                continue;
            }
            Integer first = firstRow.putIfAbsent(v, i + 1);
            if (first != null) {
                out.add(Finding.of("uniqueness", "Duplicate value", i + 1, column, v,
                        "This identifier is already used in row " + first + ".", "high", "data"));
            }
        }
    }

    // identifier columns are left out, two records with different ids can still be the same record
    private void checkDuplicateRows(List<Finding> out, CsvTable table, List<Integer> identifiers) {
        if (identifiers.size() == table.header().size()) {
            return;
        }
        Map<String, Integer> firstRow = new HashMap<>();
        for (int i = 0; i < table.rows().size(); i++) {
            StringBuilder key = new StringBuilder();
            for (int c = 0; c < table.header().size(); c++) {
                if (!identifiers.contains(c)) {
                    key.append(table.rows().get(i).get(c)).append('\u0001');
                }
            }
            Integer first = firstRow.putIfAbsent(key.toString(), i + 1);
            if (first != null) {
                out.add(Finding.of("uniqueness", "Duplicate row", i + 1, null, null,
                        "Same values as row " + first + ".", "medium", "data"));
            }
        }
    }

    // ---------- consistency ----------

    private void checkCategory(List<Finding> out, String column, List<String> values) {
        Map<String, Integer> counts = new HashMap<>();
        int filled = 0;
        int numbers = 0;
        for (String v : values) {
            if (v.isEmpty()) {
                continue;
            }
            filled++;
            counts.merge(v, 1, Integer::sum);
            if (CsvTable.toNumber(v) != null) {
                numbers++;
            }
        }
        boolean mostlyText = filled >= 3 && numbers > 0 && numbers <= filled * 0.25;

        for (int i = 0; i < values.size(); i++) {
            String v = values.get(i);
            if (v.isEmpty()) {
                continue;
            }
            if (mostlyText && CsvTable.toNumber(v) != null) {
                out.add(Finding.of("consistency", "Number in a text column", i + 1, column, v,
                        "Almost all values in this column are text.", "medium", "data"));
                continue;
            }
            String main = commonVariantOf(v, counts);
            if (main != null) {
                out.add(Finding.of("consistency", "Different spelling", i + 1, column, v,
                        "Looks like '" + main + "', which is more common in this column.",
                        "medium", "data"));
            }
        }
    }

    // the most frequent value that looks like v, or null
    private String commonVariantOf(String v, Map<String, Integer> counts) {
        String best = null;
        int bestCount = counts.get(v);
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getValue() > bestCount && similar(v, e.getKey())) {
                best = e.getKey();
                bestCount = e.getValue();
            }
        }
        return best;
    }

    private boolean similar(String a, String b) {
        String x = a.toLowerCase().replaceAll("[^\\p{L}\\p{N}]", "");
        String y = b.toLowerCase().replaceAll("[^\\p{L}\\p{N}]", "");
        if (x.isEmpty() || y.isEmpty()) {
            return false;
        }
        if (x.equals(y)) {
            return true;                         // "SETOSA" and "setosa"
        }
        Set<String> ta = words(a);
        Set<String> tb = words(b);
        if (ta.containsAll(tb) || tb.containsAll(ta)) {
            return true;                         // "setosa" and "Iris-setosa"
        }
        return Math.min(x.length(), y.length()) >= 5 && distance(x, y) <= 1;   // one typo
    }

    private Set<String> words(String s) {
        Set<String> words = new HashSet<>();
        for (String w : s.toLowerCase().split("[^\\p{L}\\p{N}]+")) {
            if (!w.isEmpty()) {
                words.add(w);
            }
        }
        return words;
    }

    // Levenshtein distance
    private int distance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            int[] cur = new int[b.length() + 1];
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1], prev[j]) + 1, prev[j - 1] + cost);
            }
            prev = cur;
        }
        return prev[b.length()];
    }

    // ---------- timeliness ----------

    private void checkDates(
            List<Finding> out,
            String column,
            List<String> values) {

        LocalDate today = LocalDate.now();

        for (int i = 0; i < values.size(); i++) {
            String value = values.get(i);

            if (value.isBlank()) {
                continue;
            }

            LocalDate date = toDate(value);

            if (date == null) {
                out.add(Finding.of(
                        "validity",
                        "Invalid date",
                        i + 1,
                        column,
                        value,
                        "The value is not a valid supported date.",
                        "high",
                        "data"
                ));
            } else if (date.isAfter(today)) {
                out.add(Finding.of(
                        "timeliness",
                        "Date in the future",
                        i + 1,
                        column,
                        value,
                        "The date is after today. This check does not determine whether older dates are stale.",
                        "medium",
                        "data"
                ));
            }
        }
    }

    private LocalDate toDate(String text) {
        if (text.length() > 10) {
            char separator = text.charAt(10);
            if (separator != 'T' && separator != ' ') {
                return null;
            }
        }
        String day = text.length() > 10 ? text.substring(0, 10) : text;
        for (DateTimeFormatter format : DATE_FORMATS) {
            try {
                return LocalDate.parse(day, format);
            } catch (DateTimeParseException ignored) {
                // try the next format
            }
        }
        return null;
    }

    // ---------- helpers ----------

    private String typeOf(JsonNode rule) {
        JsonNode type = rule.path("type");
        if (type.isArray()) {
            for (JsonNode t : type) {
                if (!t.asText().equals("null")) {
                    return t.asText();
                }
            }
            return "";
        }
        return type.asText("");
    }

    private boolean isNumberType(JsonNode rule) {
        String type = typeOf(rule);
        return type.equals("number") || type.equals("integer");
    }

    private void mark(Map<String, Set<String>> checked, String dimension, String column) {
        checked.computeIfAbsent(dimension, d -> new HashSet<>()).add(column);
    }

    // one finding per cell and dimension, the maDMP ones come first so they win
    private List<Finding> dedupe(List<Finding> findings) {
        Map<String, Finding> seen = new LinkedHashMap<>();
        for (Finding f : findings) {
            String key = f.column() == null
                    ? f.row() + "|" + f.issue() + "|" + f.explanation()
                    : f.row() + "|" + f.column() + "|" + f.dimension();
            seen.putIfAbsent(key, f);
        }
        return new ArrayList<>(seen.values());
    }

    // Score = share of data rows without a problem in this dimension.
// A dataset-level problem (row 0) counts as one extra failed check.
// A dimension that was never checked gets null, not 1.0.
    private Map<String, Double> scores(
            List<Finding> findings,
            CsvTable table,
            Map<String, Set<String>> checked) {

        Map<String, Double> scores = new LinkedHashMap<>();

        for (String dimension : DIMENSIONS) {
            Set<String> columns = checked.get(dimension);

            if (columns == null || columns.isEmpty()) {
                scores.put(dimension, null);
                continue;
            }

            Set<Integer> badRows = new HashSet<>();
            int datasetLevelIssues = 0;

            for (Finding finding : findings) {
                if (!dimension.equals(finding.dimension())) {
                    continue;
                }

                if (finding.row() <= 0) {
                    datasetLevelIssues++;
                } else {
                    badRows.add(finding.row());
                }
            }

            int totalRows = table.rows().size();
            if (totalRows == 0) {
                scores.put(dimension, null);
                continue;
            }

            // Dataset-level issues count as one affected unit each.
            int totalUnits = totalRows + datasetLevelIssues;
            int badUnits = badRows.size() + datasetLevelIssues;

            double score = 1.0 - ((double) badUnits / totalUnits);
            score = Math.max(0.0, Math.min(1.0, score));

            scores.put(dimension, Math.round(score * 1000) / 1000.0);
        }

        return scores;
    }
}