
package raise_data_quality.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.service.AiService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

@RestController
@RequestMapping("/api/ai")
public class AiController {

    private final AiService aiService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AiController(AiService aiService) {
        this.aiService = aiService;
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

        List<String> csvLines = datasetContent.lines().skip(1).toList();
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

        String analysisJson = aiService.analyzeCsv(datasetContent, madmpContent);

        JsonNode analysis = objectMapper.readTree(extractJson(analysisJson));

        // Read the findings returned by the AI.
        JsonNode findings = analysis.path("findings");


        // Correct the location of findings when the value is unique.
        for (JsonNode finding : findings) {

            // Skip findings that do not contain a usable value.
            JsonNode valueNode = finding.path("value");

            if (valueNode.isNull() || valueNode.asText().isBlank()) {
                continue;
            }

            // Search for the value in the original CSV.
            CsvLocation location = searchCsv(finding, csvColumns, csvLines);

            // Update the finding only when its location is unambiguous.
            if (location != null && finding instanceof ObjectNode findingObject) {
                findingObject.put("row", location.row());
                findingObject.put("column", location.column());
            }
        }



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

    private CsvLocation searchCsv(
            JsonNode finding,
            List<String> csvColumns,
            List<String> csvLines
    ) {
        // Read the value reported by the AI.
        String reportedValue = finding.path("value").asText("");

        // Store the matching location and count its occurrences.
        CsvLocation foundLocation = null;
        int occurrences = 0;

        // Search every data row.
        for (int rowIndex = 0; rowIndex < csvLines.size(); rowIndex++) {

            // Split the current row into its cell values.
            String[] values = csvLines.get(rowIndex).split(",", -1);


            // Check every column in the current row.
            for (int columnIndex = 0; columnIndex < values.length; columnIndex++) {

                // Read the current cell value.
                String actualValue = values[columnIndex].trim();

                // Check whether the current cell matches the reported value.
                if (actualValue.equals(reportedValue)) {
                    foundLocation = new CsvLocation(rowIndex + 1, csvColumns.get(columnIndex));
                    occurrences++;
                }
            }
        }// <--- ΤΟ FOR LOOP ΤΩΝ ΓΡΑΜΜΩΝ ΠΡΕΠΕΙ ΝΑ ΚΛΕΙΝΕΙ ΕΔΩ!

            // Return a location only when the value appears exactly once.
            if (occurrences == 1) {
                return foundLocation;
            }


            return null;
    }


    // Stores the location of a value found in the CSV.
    private record CsvLocation(int row, String column) {
    }



}