
package raise_data_quality.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.service.AiService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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

        //Perform AI Column Matching
        String matchesJson = aiService.matchColumns(
                objectMapper.writeValueAsString(csvColumns),
                payloadSchema.toString()
        );
        JsonNode columnMatches = objectMapper.readTree(matchesJson);

        // Perform AI Data Quality Analysis
        String analysisJson = aiService.analyzeCsv(datasetContent, madmpContent);
        JsonNode analysis = objectMapper.readTree(analysisJson);

        //Build the final clean response
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("datasetFilename", dataset.getOriginalFilename());
        response.put("columnMatches", columnMatches);
        response.put("analysis", analysis);

        return response;
    }
}
