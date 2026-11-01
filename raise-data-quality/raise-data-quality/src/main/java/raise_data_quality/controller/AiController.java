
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
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

@RestController
@RequestMapping("/api/ai")
public class AiController {

    private final AiService aiService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final DataQualityChecker checker;


    public AiController(AiService aiService, DataQualityChecker checker) {
        this.aiService = aiService;
        this.checker = checker;
    }


    @PostMapping("/analyze")
    public Map<String, Object> analyze(
            @RequestParam("dataset") MultipartFile dataset,
            @RequestParam("madmp") MultipartFile madmp) throws IOException {

        // Validate uploaded files
        if (dataset.isEmpty() || madmp.isEmpty()) {
            throw new IllegalArgumentException("Both dataset and maDMP files are required.");
        }

        //Read file contents into memory
        String datasetContent = new String(dataset.getBytes(), StandardCharsets.UTF_8);



        String madmpContent = new String(madmp.getBytes(), StandardCharsets.UTF_8);

        // Extract CSV column headers using Apache Commons CSV
        List<Map<String, Object>> samples = columnSamples(datasetContent);
        List<String> csvColumns = samples.stream()
                .map(s -> (String) s.get("column"))
                .toList();

        //Extract payload_schema from the maDMP JSON
        JsonNode madmpJson = objectMapper.readTree(madmpContent);
        JsonNode payloadSchema = madmpJson
                .path("dmp")
                .path("dataset")
                .path(0)
                .path("distribution")
                .path(0)
                .path("component_configuration")
                .path("payload_schema");

        if (!payloadSchema.has("properties")) {
            throw new IllegalArgumentException(
                    "No payload_schema with properties was found in the maDMP file.");
        }

        String matchesJson = aiService.describeColumns(
                objectMapper.writeValueAsString(samples),
                payloadSchema.toString()
        );

        JsonNode columnMatches = cleanMatches(
                objectMapper.readTree(extractJson(matchesJson)),
                csvColumns,
                payloadSchema
        );

        // deterministic checks
        List<DataQualityChecker.Finding> findings =
                checker.check(datasetContent, payloadSchema, columnMatches);

        long matchedCount = 0;
        for (JsonNode m : columnMatches.path("matches")) {
            if (m.path("matched").asBoolean(false)) matchedCount++;
        }

        String summary;
        if (matchedCount == 0) {
            summary = "No CSV columns could be matched to the maDMP schema, so no validation was performed.";
        } else if (findings.isEmpty()) {
            summary = "No data quality issues found in " + matchedCount + " matched column(s).";
        } else {
            summary = findings.size() + " data quality issue(s) found.";
        }

        ObjectNode analysis = objectMapper.createObjectNode();
        analysis.put("summary", summary);
        analysis.put("matchedColumns", matchedCount);
        analysis.set("findings", objectMapper.valueToTree(findings));



        //Build the final clean response
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("datasetFilename", dataset.getOriginalFilename());
        response.put("columnMatches", columnMatches);
        response.put("analysis", analysis);

        return response;
    }

    private String extractJson(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start == -1 || end == -1 || end < start) {
            throw new IllegalStateException("The AI response did not contain valid JSON.");
        }
        return raw.substring(start, end + 1);
    }

    private List<Map<String, Object>> columnSamples(String csv) throws IOException {
        try (CSVParser parser = CSVFormat.RFC4180.parse(new StringReader(csv))) {
            List<CSVRecord> recs = parser.getRecords();
            if (recs.isEmpty()) return List.of();

            List<String> header = recs.get(0).toList();
            List<Map<String, Object>> out = new ArrayList<>();

            for (int c = 0; c < header.size(); c++) {
                List<String> samples = new ArrayList<>();
                for (int r = 1; r < recs.size() && samples.size() < 5; r++) {
                    CSVRecord rec = recs.get(r);
                    if (c < rec.size() && !rec.get(c).isBlank()) {
                        samples.add(rec.get(c).trim());
                    }
                }
                out.add(Map.of("column", header.get(c).trim(), "samples", samples));
            }
            return out;
        }
    }

    private JsonNode cleanMatches(JsonNode matches, List<String> csvColumns, JsonNode payloadSchema) {
        for (JsonNode m : matches.path("matches")) {
            String col = m.path("csvColumn").asText();
            String field = m.path("schemaField").asText("");

            boolean ok = csvColumns.contains(col)
                    && payloadSchema.path("properties").has(field)
                    && m.path("confidence").asDouble(0) >= 0.5;

            if (!ok && m instanceof ObjectNode node) {
                node.put("matched", false);
                node.putNull("schemaField");
            }
        }
        return matches;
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