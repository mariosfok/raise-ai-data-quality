package raise_data_quality.controller;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.quality.CsvTable;
import raise_data_quality.quality.Finding;
import raise_data_quality.quality.QualityChecker;
import raise_data_quality.quality.QualityChecker.ColumnInfo;
import raise_data_quality.service.AiService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import raise_data_quality.service.CsvProfilerService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;



@CrossOrigin(origins = "http://localhost:5173")
@RestController
@RequestMapping("/api/ai")
public class AiController {

    private final AiService aiService;
    private final QualityChecker checker;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final CsvProfilerService csvProfilerService ;

    public AiController(
            AiService aiService,
            QualityChecker checker,
            CsvProfilerService csvProfilerService
    ) {
        this.aiService = aiService;
        this.checker = checker;
        this.csvProfilerService = csvProfilerService;
    }

    @PostMapping("/analyze")
    public Map<String, Object> analyze(
            @RequestParam("dataset") MultipartFile dataset,
            @RequestParam("madmp") MultipartFile madmp) throws IOException {

        if (dataset.isEmpty() || madmp.isEmpty()) {
            throw new IllegalArgumentException("Both dataset and maDMP files are required.");
        }

        CsvTable table = CsvTable.parse(new String(dataset.getBytes(), StandardCharsets.UTF_8));
        if (table.rows().isEmpty()) {
            throw new IllegalArgumentException("The dataset has no data rows.");
        }
        JsonNode schema = readSchema(new String(madmp.getBytes(), StandardCharsets.UTF_8));

        List<String> warnings = new ArrayList<>();

        // 1. the AI tells us what each column is
        List<ColumnInfo> infos = describe(table, schema, warnings);

        // 2. all the checks run in Java
        QualityChecker.Result result = checker.check(table, schema, infos);
        // 3. AI independently analyzes the actual dataset
        Map<String, Object> aiAnalysis = analyzeWithAi(
                dataset.getOriginalFilename(),
                table,
                schema,
                warnings
        );

        // 3. the AI explains what was found
        String report = "";
        if (!result.findings().isEmpty()) {
            try {
                report = addNotes(result.findings(), result.scores());
            } catch (RuntimeException e) {
                warnings.add("The AI could not write the explanations (" + e.getMessage() + ")");
            }
        }

        // 4. the answer for the frontend
        Map<String, Object> response = buildResponse(
                dataset.getOriginalFilename(),
                table,
                infos,
                result,
                report,
                warnings
        );

        response.put("aiAnalysis", aiAnalysis);

        return response;    }

    private Map<String, Object> analyzeWithAi(
            String filename,
            CsvTable table,
            JsonNode schema,
            List<String> warnings
    ) {
        Map<String, Object> result = new LinkedHashMap<>();

        try {
            // 1. Generate dataset profile
            CsvProfilerService.DatasetProfile profile =
                    csvProfilerService.profile(filename, table);

            String profileJson = objectMapper.writeValueAsString(profile);

            // 2. Prepare actual CSV records for the AI
            int maxRows = 100;

            List<Map<String, Object>> records = new ArrayList<>();

            for (int i = 0; i < Math.min(table.rows().size(), maxRows); i++) {

                Map<String, Object> record = new LinkedHashMap<>();

                // Data rows start at 1 (header is excluded)
                record.put("row", i + 1);

                Map<String, String> values = new LinkedHashMap<>();

                for (int j = 0; j < table.header().size(); j++) {
                    values.put(
                            table.header().get(j),
                            table.rows().get(i).get(j)
                    );
                }

                record.put("values", values);
                records.add(record);
            }

            // 3. Include sampling information
            Map<String, Object> recordsPayload = new LinkedHashMap<>();

            recordsPayload.put("totalRows", table.rows().size());
            recordsPayload.put("analyzedRows", records.size());

            recordsPayload.put(
                    "samplingStrategy",
                    table.rows().size() > maxRows
                            ? "first_100_rows"
                            : "all_rows"
            );

            recordsPayload.put("records", records);

            String recordsJson =
                    objectMapper.writeValueAsString(recordsPayload);

            // 4. Ask the AI to analyze the data
            String answer = aiService.analyzeDataQuality(
                    profileJson,
                    recordsJson,
                    schema.toString()
            );

            JsonNode analysis = objectMapper.readTree(extractJson(answer));

            // 5. Validate the AI findings against the actual dataset
            List<Map<String, Object>> validFindings = validateAiFindings(
                    analysis.path("findings"),
                    table,
                    records.size()
            );

            result.put("findings", validFindings);
            result.put("observations", readStringArray(analysis.path("observations")));
            result.put("uncertainties", readStringArray(analysis.path("uncertainties")));
            result.put("analyzedRows", records.size());
            result.put("totalRows", table.rows().size());

        } catch (RuntimeException e) {
            warnings.add(
                    "AI data quality analysis failed: " + e.getMessage()
            );

            result.put("findings", List.of());
            result.put("observations", List.of());
            result.put("uncertainties", List.of());
            result.put("analyzedRows", 0);
            result.put("totalRows", table.rows().size());
        }

        return result;
    }

    private List<String> readStringArray(JsonNode node) {
        List<String> values = new ArrayList<>();

        if (node.isArray()) {
            for (JsonNode item : node) {
                if (item.isString()) {
                    values.add(item.asText());
                }
            }
        }

        return values;
    }

    private List<Map<String, Object>> validateAiFindings(
            JsonNode findings,
            CsvTable table,
            int analyzedRows
    ) {
        List<Map<String, Object>> validFindings = new ArrayList<>();

        Set<String> usedFindings = new HashSet<>();

        Set<String> validDimensions = new HashSet<>(
                QualityChecker.DIMENSIONS
        );

        for (JsonNode finding : findings) {

            String dimension = finding.path("dimension").asText("");
            int row = finding.path("row").asInt(-1);
            String column = finding.path("column").asText("");
            String value = finding.path("value").asText("");

            String issue = finding.path("issue").asText("");
            String explanation = finding.path("explanation").asText("");
            String suggestion = finding.path("suggestion").asText("");

            String severity = finding.path("severity").asText("");

            double confidence = finding.path("confidence").asDouble(-1);

            // Check dimension
            if (!validDimensions.contains(dimension)) {
                continue;
            }

            // Check row number
            if (row < 0 || row > analyzedRows) {
                continue;
            }

            // Check severity
            if (!Set.of("low", "medium", "high").contains(severity)) {
                continue;
            }

            // Check confidence
            if (confidence < 0.70 || confidence > 1.0) {
                continue;
            }

            if (issue.isBlank() || explanation.isBlank()) {
                continue;
            }

            // Dataset-level finding
            if (row == 0) {
                if (!column.isBlank() || !value.isBlank()) {
                    continue;
                }
            } else {
                // Check that the column actually exists
                int columnIndex = table.header().indexOf(column);

                if (columnIndex < 0) {
                    continue;
                }

                // Check that the value matches the actual CSV cell
                String actualValue = table.rows()
                        .get(row - 1)
                        .get(columnIndex);

                if (!actualValue.equals(value)) {
                    continue;
                }
            }

            // Avoid duplicate findings
            String key = dimension + "|" + row + "|" + column + "|" + issue;

            if (!usedFindings.add(key)) {
                continue;
            }

            Map<String, Object> validated = new LinkedHashMap<>();

            validated.put("dimension", dimension);
            validated.put("row", row);
            validated.put("column", column);
            validated.put("value", value);
            validated.put("issue", issue);
            validated.put("explanation", explanation);
            validated.put("suggestion", suggestion);
            validated.put("severity", severity);
            validated.put("confidence", confidence);

            validFindings.add(validated);
        }

        return validFindings;
    }

    private Map<String, Object> buildResponse(String filename, CsvTable table, List<ColumnInfo> infos,
                                              QualityChecker.Result result, String report,
                                              List<String> warnings) {
        List<Finding> findings = result.findings();

        // how every column was understood
        List<Map<String, Object>> columns = new ArrayList<>();
        int matched = 0;
        for (String name : table.header()) {
            Map<String, Object> column = new LinkedHashMap<>();
            column.put("column", name);
            column.put("role", result.roles().get(name));
            column.put("schemaField", null);
            for (ColumnInfo info : infos) {
                if (info.name().equals(name)) {
                    column.put("schemaField", info.field());
                }
            }
            if (column.get("schemaField") != null) {
                matched++;
            }
            columns.add(column);
        }

        // one entry per quality dimension
        List<Map<String, Object>> dimensions = new ArrayList<>();
        for (String name : QualityChecker.DIMENSIONS) {
            Map<String, Object> dimension = new LinkedHashMap<>();
            dimension.put("name", name);
            dimension.put("score", result.scores().get(name));   // null = not checked
            dimension.put("findings", findings.stream().filter(f -> f.dimension().equals(name)).toList());
            dimensions.add(dimension);
        }

        String summary = findings.isEmpty()
                ? "No data quality issues found."
                : findings.size() + " data quality issue(s) found.";
        if (matched == 0) {
            summary += " No column was matched to the maDMP schema, so only generic checks were done.";
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("datasetFilename", filename);
        response.put("rows", table.rows().size());
        response.put("summary", summary);
        response.put("report", report);
        response.put("columns", columns);
        response.put("dimensions", dimensions);
        response.put("warnings", warnings);
        return response;
    }

    private JsonNode readSchema(String madmpContent) {
        JsonNode madmp;
        try {
            madmp = objectMapper.readTree(madmpContent);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("The maDMP file is not valid JSON.");
        }

        JsonNode schema = findKey(madmp, "payload_schema");
        if (schema == null || !schema.has("properties")) {
            throw new IllegalArgumentException("No payload_schema with properties was found in the maDMP file.");
        }
        return schema;
    }

    // if the AI fails we continue without it, and tell the user
    private List<ColumnInfo> describe(CsvTable table, JsonNode schema, List<String> warnings) {
        try {
            String answer = aiService.describeColumns(
                    objectMapper.writeValueAsString(table.summary()), schema.toString());
            return readColumns(objectMapper.readTree(extractJson(answer)), table, schema);
        } catch (RuntimeException e) {
            warnings.add("The AI could not describe the columns, so only generic checks were done ("
                    + e.getMessage() + ")");
            return List.of();
        }
    }

    // keeps only the answers that make sense for this dataset and schema
    private List<ColumnInfo> readColumns(JsonNode answer, CsvTable table, JsonNode schema) {
        List<ColumnInfo> infos = new ArrayList<>();
        Set<String> usedFields = new HashSet<>();

        for (JsonNode c : answer.path("columns")) {
            String name = c.path("column").asText();
            if (!table.header().contains(name)) {
                continue;
            }

            JsonNode fieldNode = c.path("schemaField");
            String field = fieldNode.isString() ? fieldNode.asText() : null;
            double confidence = c.path("confidence").asDouble(0);

            boolean valid = field != null
                    && schema.path("properties").has(field)
                    && confidence >= 0.5
                    && usedFields.add(field);

            infos.add(new ColumnInfo(name, c.path("role").asText("text"),
                    valid ? field : null, confidence));
        }
        return infos;
    }

    // writes the AI notes into the findings and returns the report
    private String addNotes(List<Finding> findings, Map<String, Double> scores) {
        List<Map<String, Object>> brief = new ArrayList<>();
        for (int i = 0; i < Math.min(findings.size(), 30); i++) {
            Finding f = findings.get(i);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("index", i);
            item.put("issue", f.issue());
            item.put("column", f.column());
            item.put("value", f.value());
            item.put("detail", f.explanation());
            brief.add(item);
        }

        String json = aiService.explain(
                objectMapper.writeValueAsString(brief), objectMapper.writeValueAsString(scores));
        JsonNode answer = objectMapper.readTree(extractJson(json));

        Pattern rowMention = Pattern.compile("(?i)\\brows?\\s*\\d+");
        for (JsonNode item : answer.path("items")) {
            int index = item.path("index").asInt(-1);
            String note = item.path("note").asText("");
            // a note that talks about a row number is not trusted
            if (index >= 0 && index < findings.size() && !rowMention.matcher(note).find()) {
                findings.set(index, findings.get(index).withNote(note));
            }
        }
        return answer.path("report").asText("");
    }

    private JsonNode findKey(JsonNode node, String key) {
        if (node.has(key)) {
            return node.get(key);
        }
        for (JsonNode child : node) {
            JsonNode found = findKey(child, key);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private String extractJson(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start == -1 || end < start) {
            throw new IllegalStateException("The AI response did not contain valid JSON.");
        }
        return raw.substring(start, end + 1);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
    }
}