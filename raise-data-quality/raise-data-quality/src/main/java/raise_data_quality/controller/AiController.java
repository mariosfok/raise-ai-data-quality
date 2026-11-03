package raise_data_quality.controller;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.service.AiService;
import raise_data_quality.validation.DataQualityChecker;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/ai")
public class AiController {

    // The categories of the answer, always in this order.
    // The first four come from the Java checker, "plausibility" is added by the AI.
    private static final List<String> CATEGORIES =
            List.of("completeness", "validity", "uniqueness", "consistency", "plausibility");

    private static final Pattern NUMBER =
            Pattern.compile("[-+]?\\d+([.,]\\d+)?([eE][-+]?\\d+)?");

    private static final double MIN_CONFIDENCE = 0.5;

    // If the AI points at a value that appears in more rows than this,
    // it is reported once for the whole column instead of once per row.
    private static final int MAX_ROWS_PER_VALUE = 5;

    private record Csv(List<String> header, List<List<String>> rows) {}

    private final AiService aiService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final DataQualityChecker checker;

    public AiController(AiService aiService, DataQualityChecker checker) {
        this.aiService = aiService;
        this.checker = checker;
    }

    @PostMapping("/analyze")
    public Map<String, Object> analyze(
            @RequestParam("dataset") MultipartFile datasetFile,
            @RequestParam("madmp") MultipartFile madmpFile) throws Exception {

        // 1. Check uploaded files
        if (datasetFile == null || datasetFile.isEmpty()) {
            throw new IllegalArgumentException("Dataset CSV file is required.");
        }

        if (madmpFile == null || madmpFile.isEmpty()) {
            throw new IllegalArgumentException("maDMP JSON file is required.");
        }

        // 2. Read file contents
        String datasetContent = new String(
                datasetFile.getBytes(),
                StandardCharsets.UTF_8
        );

        String madmpContent = new String(
                madmpFile.getBytes(),
                StandardCharsets.UTF_8
        );

        // 3. Read CSV
        Csv csv = readCsv(datasetContent);

        if (csv.header().isEmpty()) {
            throw new IllegalArgumentException("CSV file has no columns.");
        }

        // 4. Create CSV profile
        List<Map<String, Object>> profile = profile(csv);
        String profileJson = objectMapper.writeValueAsString(profile);

        // 5. Read maDMP
        JsonNode madmpRoot = objectMapper.readTree(madmpContent);
        JsonNode datasets = madmpRoot.path("dmp").path("dataset");

        if (!datasets.isArray() || datasets.isEmpty()) {
            throw new IllegalArgumentException(
                    "No datasets found in the maDMP file."
            );
        }

        // 6. Find the dataset that describes the CSV
        JsonNode matchingDataset = findMatchingDataset(
                datasets,
                csv.header()
        );

        if (matchingDataset == null) {
            throw new IllegalArgumentException(
                    "Could not identify a matching dataset in the maDMP."
            );
        }

        // 7. Search for an existing payload_schema
        JsonNode payloadSchema = findPayloadSchema(matchingDataset);
        boolean generatedSchema = false;

        // 8. Generate a schema with AI if no valid schema exists
        if (payloadSchema == null || !isValidPayloadSchema(payloadSchema)) {

            String datasetMetadataJson = objectMapper.writeValueAsString(
                    extractDatasetMetadata(matchingDataset)
            );

            String generatedSchemaJson = aiService.generatePayloadSchema(
                    profileJson,
                    datasetMetadataJson
            );

            payloadSchema = objectMapper.readTree(generatedSchemaJson);

            if (!isValidPayloadSchema(payloadSchema)) {
                throw new IllegalStateException(
                        "AI generated an invalid payload schema."
                );
            }

            generatedSchema = true;
        }

        // 9. Ask AI to match CSV columns with schema fields
        String columnMatchesJson = aiService.describeColumns(
                profileJson,
                payloadSchema.toString()
        );

        JsonNode rawMatches = objectMapper.readTree(
                extractJson(columnMatchesJson)
        );

        // 10. Clean and validate column matches
        // cleanMatches requires: raw matches, CSV headers, and schema
        JsonNode columnMatches = cleanMatches(
                rawMatches,
                csv.header(),
                payloadSchema
        );

        // 11. Create CSV column -> schema field mapping
        Map<String, String> fieldByColumn = new LinkedHashMap<>();

        int matchedCount = 0;

        for (JsonNode match : columnMatches.path("columns")) {

            if (match.path("matched").asBoolean(false)) {

                String column = match.path("column").asText();
                String schemaField = match.path("schemaField").asText();

                fieldByColumn.put(column, schemaField);
                matchedCount++;
            }
        }

        // 12. Run deterministic Java validation
        List<DataQualityChecker.Finding> javaFindings = checker.check(
                datasetContent,
                payloadSchema,
                columnMatches
        );

        // 13. Convert Java findings to the common response format
        List<Map<String, Object>> allIssues = new ArrayList<>();

        for (DataQualityChecker.Finding finding : javaFindings) {

            Map<String, Object> item = new LinkedHashMap<>();

            item.put("dimension", finding.dimension());
            item.put("location", location(finding.row(), finding.column()));
            item.put("row", finding.row());
            item.put("column", finding.column());
            item.put("value", finding.value());
            item.put("issue", finding.issue());
            item.put("explanation", finding.explanation());
            item.put("severity", finding.severity());
            item.put("source", "java");

            allIssues.add(item);
        }

        // 14. Run AI-assisted semantic quality checks
        boolean aiChecked = false;

        try {
            List<Map<String, Object>> aiFindings = aiIssues(
                    csv,
                    profile,
                    fieldByColumn,
                    payloadSchema,
                    javaFindings
            );

            allIssues.addAll(aiFindings);
            aiChecked = true;

        } catch (RuntimeException e) {
            // Keep Java findings even if the AI check fails.
        }

        // 15. Build analysis response
        Map<String, Object> analysis = new LinkedHashMap<>();

        analysis.put(
                "summary",
                summary(matchedCount, csv.header().size(), allIssues.size())
        );

        analysis.put("matchedColumns", columnMatches.path("columns"));
        analysis.put("totalIssues", allIssues.size());
        analysis.put("aiChecked", aiChecked);
        analysis.put("findings", groupByCategory(allIssues));

        // 16. Build final response
        Map<String, Object> response = new LinkedHashMap<>();

        response.put("datasetFilename", datasetFile.getOriginalFilename());
        response.put(
                "schemaSource",
                generatedSchema ? "AI_GENERATED" : "MADMP"
        );
        response.put("columnMatches", columnMatches);
        response.put("analysis", analysis);

        return response;
    }



    // ---------- reading the CSV ----------

    private Csv readCsv(String content) throws IOException {
        if (content.startsWith("﻿")) {
            content = content.substring(1);
        }
        try (CSVParser parser = CSVFormat.RFC4180.parse(new StringReader(content))) {
            List<CSVRecord> records = parser.getRecords();
            if (records.isEmpty()) {
                return new Csv(List.of(), List.of());
            }

            List<String> header = new ArrayList<>();
            for (String name : records.get(0).toList()) {
                header.add(name.trim());
            }

            // every row gets exactly as many cells as the header
            List<List<String>> rows = new ArrayList<>();
            for (int r = 1; r < records.size(); r++) {
                CSVRecord rec = records.get(r);
                List<String> row = new ArrayList<>();
                for (int c = 0; c < header.size(); c++) {
                    row.add(c < rec.size() ? rec.get(c).trim() : "");
                }
                rows.add(row);
            }
            return new Csv(header, rows);
        }
    }

    // What the AI sees of every column. It is computed over ALL rows,
    // so the AI does not judge the dataset by its first few rows only.
    private List<Map<String, Object>> profile(Csv csv) {
        List<Map<String, Object>> out = new ArrayList<>();

        for (int c = 0; c < csv.header().size(); c++) {
            Map<String, Integer> counts = new LinkedHashMap<>();
            int empty = 0;
            int numbers = 0;
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;

            for (List<String> row : csv.rows()) {
                String v = row.get(c);
                if (v.isEmpty()) {
                    empty++;
                    continue;
                }
                counts.merge(v, 1, Integer::sum);
                Double x = toNumber(v);
                if (x != null) {
                    numbers++;
                    min = Math.min(min, x);
                    max = Math.max(max, x);
                }
            }

            Map<String, Object> column = new LinkedHashMap<>();
            column.put("column", csv.header().get(c));
            column.put("rows", csv.rows().size());
            column.put("empty", empty);
            column.put("distinct", counts.size());
            column.put("numbers", numbers);
            if (numbers > 0) {
                column.put("min", min);
                column.put("max", max);
            }
            column.put("examples", counts.keySet().stream().limit(5).toList());
            if (counts.size() <= 10) {
                column.put("valueCounts", counts);
            }
            out.add(column);
        }
        return out;
    }

    private Double toNumber(String s) {
        if (!NUMBER.matcher(s).matches()) {
            return null;
        }
        return Double.parseDouble(s.replace(',', '.'));
    }

    // ---------- column matching ----------

    // Builds a clean list: one entry per CSV column, in CSV order, with the same keys every time.
    private JsonNode cleanMatches(JsonNode raw, List<String> header, JsonNode payloadSchema) {
        Set<String> usedFields = new HashSet<>();
        ArrayNode columns = objectMapper.createArrayNode();

        for (String name : header) {
            JsonNode suggestion = null;
            for (JsonNode m : raw.path("columns")) {
                if (m.path("column").asText("").trim().equals(name)) {
                    suggestion = m;
                    break;
                }
            }

            String role = "text";
            String field = "";
            double confidence = 0;
            if (suggestion != null) {
                role = suggestion.path("role").asText("text");
                if (suggestion.path("schemaField").isString()) {
                    field = suggestion.path("schemaField").asText("");
                }
                confidence = suggestion.path("confidence").asDouble(0);
            }

            // a field has to exist in the schema, the AI has to be sure enough,
            // and no other column may already use it
            boolean ok = !field.isBlank()
                    && payloadSchema.path("properties").has(field)
                    && confidence >= MIN_CONFIDENCE
                    && usedFields.add(field);

            ObjectNode node = objectMapper.createObjectNode();
            node.put("column", name);
            node.put("role", role);
            if (ok) {
                node.put("schemaField", field);
            } else {
                node.putNull("schemaField");
            }
            node.put("confidence", Math.round(confidence * 100) / 100.0);
            node.put("matched", ok);
            columns.add(node);
        }

        ObjectNode result = objectMapper.createObjectNode();
        result.set("columns", columns);
        return result;
    }

    // ---------- AI quality check ----------

    private List<Map<String, Object>> aiIssues(
            Csv csv,
            List<Map<String, Object>> profile,
            Map<String, String> fieldByColumn,
            JsonNode payloadSchema,
            List<DataQualityChecker.Finding> alreadyFound) {

        // The AI only gets the columns that belong to the maDMP, each with its rule.
        // Columns like "Id" that are not in the schema are not its business.
        List<Map<String, Object>> forAi = new ArrayList<>();
        for (Map<String, Object> column : profile) {
            String field = fieldByColumn.get((String) column.get("column"));
            if (field == null) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>(column);
            entry.put("schemaField", field);
            entry.put("schemaRule", payloadSchema.path("properties").path(field));
            forAi.add(entry);
        }

        String answer = aiService.assessDataQuality(
                objectMapper.writeValueAsString(forAi),
                payloadSchema.toString());
        JsonNode found = objectMapper.readTree(extractJson(answer)).path("findings");

        // cells that the Java checker already reported
        Set<String> taken = new HashSet<>();

        for (DataQualityChecker.Finding finding : alreadyFound) {
            taken.add(finding.row() + "|" + finding.column());
        }

        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode f : found) {
            String column = f.path("column").asText("");
            if (!fieldByColumn.containsKey(column)) {
                continue;
            }

            String value = f.path("value").isString() ? f.path("value").asText() : null;
            if (value != null && value.isBlank()) {
                value = null;
            }

            String dimension = f.path("dimension").asText("plausibility");
            if (!CATEGORIES.contains(dimension)) {
                dimension = "plausibility";
            }

            // The AI does not know row numbers, so Java finds the rows of the value.
            List<Integer> rows = value == null ? List.of() : rowsOf(csv, column, value);
            if (value != null && rows.isEmpty()) {
                continue;   // the value is not in the data, so the AI invented it
            }
            if (rows.isEmpty() || rows.size() > MAX_ROWS_PER_VALUE) {
                rows = List.of(0);   // 0 = the whole column
            }

            for (int row : rows) {
                if (row > 0 && !taken.add(row + "|" + column)) {
                    continue;
                }
                out.add(issue(dimension, row, column, value,
                        f.path("issue").asText(""),
                        f.path("explanation").asText(""),
                        f.path("severity").asText("medium"),
                        "ai"));
            }
        }
        return out;
    }

    private List<Integer> rowsOf(Csv csv, String column, String value) {
        int c = csv.header().indexOf(column);
        List<Integer> rows = new ArrayList<>();
        if (c < 0) {
            return rows;
        }
        Double wanted = toNumber(value);
        for (int r = 0; r < csv.rows().size(); r++) {
            String cell = csv.rows().get(r).get(c);
            boolean same = cell.equals(value)
                    || (wanted != null && wanted.equals(toNumber(cell)));
            if (same) {
                rows.add(r + 1);   // the first data row is row 1
            }
        }
        return rows;
    }

    // ---------- building the answer ----------

    // One problem as it appears in the answer. "row" is never null:
    // 0 means the problem is about the whole column or the whole dataset.
    private Map<String, Object> issue(String dimension, int row, String column, String value,
                                      String issue, String explanation, String severity,
                                      String source) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("dimension", dimension);
        item.put("location", location(row, column));
        item.put("row", row);
        item.put("column", column);
        item.put("value", value);
        item.put("issue", issue);
        item.put("explanation", explanation);
        item.put("severity", severity);
        item.put("source", source);
        return item;
    }

    private String location(int row, String column) {
        if (column == null) {
            return "whole dataset";
        }
        if (row <= 0) {
            return "column " + column + " (all rows)";
        }
        return "row " + row + ", column " + column;
    }

    // completeness: [...], validity: [...], ... Every category is always present.
    private Map<String, List<Map<String, Object>>> groupByCategory(List<Map<String, Object>> issues) {
        Map<String, List<Map<String, Object>>> grouped = new LinkedHashMap<>();
        for (String category : CATEGORIES) {
            grouped.put(category, new ArrayList<>());
        }

        for (Map<String, Object> item : issues) {
            String category = (String) item.get("dimension");

            // the category is the key, so it is not repeated inside every item
            Map<String, Object> copy = new LinkedHashMap<>(item);
            copy.remove("dimension");
            grouped.computeIfAbsent(category, k -> new ArrayList<>()).add(copy);
        }

        Comparator<Map<String, Object>> byPlace = Comparator
                .comparingInt((Map<String, Object> m) -> (Integer) m.get("row"))
                .thenComparing(m -> String.valueOf(m.get("column")));
        grouped.values().forEach(list -> list.sort(byPlace));
        return grouped;
    }

    private String summary(int matched, int columns, int issues) {
        if (matched == 0) {
            return "No CSV columns could be matched to the maDMP schema, so no validation was performed.";
        }
        String matching = matched + " of " + columns + " columns matched to the maDMP. ";
        if (issues == 0) {
            return matching + "No data quality issues found.";
        }
        return matching + issues + " data quality issue(s) found.";
    }

    private String extractJson(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start == -1 || end == -1 || end < start) {
            throw new IllegalStateException("The AI response did not contain valid JSON.");
        }
        return raw.substring(start, end + 1);
    }
    private JsonNode findMatchingDataset(JsonNode datasets, List<String> csvHeaders) {

        if (datasets == null || !datasets.isArray() || datasets.isEmpty()) {
            return null;
        }

        // If the maDMP contains only one dataset, select it.
        if (datasets.size() == 1) {
            return datasets.get(0);
        }

        if (!datasets.isArray() || datasets.isEmpty()) {
            return null;
        }

        JsonNode bestDataset = null;
        int bestScore = 0;

        for (JsonNode dataset : datasets) {

            String datasetText = dataset.toString().toLowerCase();

            int score = 0;

            for (String header : csvHeaders) {

                String normalizedHeader = header
                        .toLowerCase()
                        .replaceAll("[^a-z0-9]", "");

                if (normalizedHeader.length() < 3) {
                    continue;
                }

                String normalizedDataset = datasetText
                        .replaceAll("[^a-z0-9]", "");

                if (normalizedDataset.contains(normalizedHeader)) {
                    score++;
                }
            }

            if (score > bestScore) {
                bestScore = score;
                bestDataset = dataset;
            }
        }

        return bestDataset;
    }
    private JsonNode findPayloadSchema(JsonNode node) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }

        if (node.isObject()) {

            JsonNode schema = node.get("payload_schema");

            if (isValidPayloadSchema(schema)) {
                return schema;
            }

            for (var field : node.properties()) {

                JsonNode result = findPayloadSchema(field.getValue());

                if (result != null) {
                    return result;
                }
            }
        }

        if (node.isArray()) {

            for (JsonNode item : node) {

                JsonNode result = findPayloadSchema(item);

                if (result != null) {
                    return result;
                }
            }
        }

        return null;
    }


    private boolean isValidPayloadSchema(JsonNode schema) {

        if (schema == null || !schema.isObject()) {
            return false;
        }

        if (!"object".equals(schema.path("type").asText())) {
            return false;
        }

        JsonNode properties = schema.path("properties");

        if (!properties.isObject() || properties.isEmpty()) {
            return false;
        }

        for (var field : properties.properties()) {

            JsonNode fieldSchema = field.getValue();

            if (!fieldSchema.isObject()) {
                return false;
            }

            String type = fieldSchema.path("type").asText();

            if (!List.of(
                    "string",
                    "number",
                    "integer",
                    "boolean",
                    "array",
                    "object"
            ).contains(type)) {
                return false;
            }
        }

        return true;
    }
    private Map<String, Object> extractDatasetMetadata(JsonNode dataset) {

        Map<String, Object> metadata = new LinkedHashMap<>();

        metadata.put("title", dataset.path("title"));
        metadata.put("description", dataset.path("description"));
        metadata.put("distribution", dataset.path("distribution"));

        return metadata;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler({IllegalStateException.class, RestClientException.class})
    public ResponseEntity<Map<String, String>> aiError(Exception e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", "The AI server failed or is not reachable: " + e.getMessage()));
    }
}