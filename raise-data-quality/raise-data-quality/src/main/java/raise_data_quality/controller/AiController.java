
package raise_data_quality.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.service.AiService;
import raise_data_quality.service.DataQualityChecker;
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

        List<String> csvLines = datasetContent.lines()
                .skip(1)
                .filter(l -> !l.isBlank())
                .toList();

        String madmpContent = new String(madmp.getBytes(), StandardCharsets.UTF_8);

        // Extract CSV column headers
        String firstLine = datasetContent.lines().findFirst().orElse("");
        List<String> csvColumns = Arrays.stream(firstLine.split(","))
                .map(String::trim)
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

        String matchesJson = aiService.matchColumns(
                objectMapper.writeValueAsString(csvColumns),
                payloadSchema.toString()
        );

        JsonNode columnMatches = objectMapper.readTree(extractJson(matchesJson));

        // numeric columns, derived from the maDMP schema via the AI column matches
        Set<String> numericCols = new HashSet<>();
        for (JsonNode m : columnMatches.path("matches")) {
            if (!m.path("matched").asBoolean(false)) continue;

            String schemaField = m.path("schemaField").asText("");
            String type = payloadSchema.path("properties").path(schemaField).path("type").asText("");

            if (type.equals("number") || type.equals("integer")) {
                numericCols.add(m.path("csvColumn").asText());
            }
        }

        // columns that must be unique (here: any column named "id")
        Set<String> uniqueCols = csvColumns.stream()
                .filter(c -> c.equalsIgnoreCase("id"))
                .collect(Collectors.toSet());

       // deterministic checks
        List<DataQualityChecker.Finding> findings =
                checker.check(csvColumns, csvLines, payloadSchema, columnMatches);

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
}