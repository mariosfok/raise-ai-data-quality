
package raise_data_quality.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import java.io.StringReader;

import java.io.StringReader;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.service.AiService;
import raise_data_quality.validation.DataQualityChecker;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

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
        List<String> csvColumns;

        try (CSVParser parser = CSVFormat.RFC4180.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .get()
                .parse(new StringReader(datasetContent))) {

            csvColumns = parser.getHeaderNames().stream()
                    .map(String::trim)
                    .toList();
        }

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

        String matchesJson = aiService.matchColumns(
                objectMapper.writeValueAsString(columnSamples(datasetContent)),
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

        ObjectNode analysis = objectMapper.createObjectNode();
        analysis.put("summary", findings.isEmpty()
                ? "No data quality issues found."
                : findings.size() + " data quality issue(s) found.");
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
            throw new IllegalStateException(
                    "AI response was truncated or contained no JSON (likely ran out of max_tokens during reasoning)."
            );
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

    // Πετάει αντιστοιχίσεις που δεν στέκουν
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
}