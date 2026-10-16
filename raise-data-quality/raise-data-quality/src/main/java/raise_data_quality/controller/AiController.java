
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

        if (dataset.isEmpty() || madmp.isEmpty()) {
            throw new IllegalArgumentException(
                    "Both dataset and maDMP files are required"
            );
        }

        String datasetContent = new String(
                dataset.getBytes(),
                java.nio.charset.StandardCharsets.UTF_8
        );
        String firstLine = datasetContent.lines()
                .findFirst()
                .orElse("");

        List<String> csvColumns = java.util.Arrays.stream(firstLine.split(","))
                .map(String::trim)
                .toList();

        List<String> csvRows = datasetContent.lines()
                .skip(1)
                .toList();
        int totalRows = csvRows.size();


        long emptyCells = csvRows.stream()
                .flatMap(row -> java.util.Arrays.stream(row.split(",", -1)))
                .filter(value -> value.trim().isEmpty())
                .count();

        int totalCells = totalRows * csvColumns.size();

        double completeness = totalCells == 0
                ? 100.0
                : (double) (totalCells - emptyCells) / totalCells * 100;
        String madmpContent = new String(
                madmp.getBytes(),
                java.nio.charset.StandardCharsets.UTF_8
        );

        JsonNode madmpJson = objectMapper.readTree(madmpContent);

        JsonNode payloadSchema = madmpJson
                .path("dmp")
                .path("dataset")
                .path(0)
                .path("distribution")
                .path(0)
                .path("component_configuration")
                .path("payload_schema");


        Map<String, Object> response = new LinkedHashMap<>();
        response.put("totalRows", totalRows);
        response.put("emptyCells", emptyCells);

        response.put("completeness", Math.round(completeness * 100.0) / 100.0);

        response.put("message", "Both files were received successfully");
        response.put("payloadSchema", payloadSchema);
        response.put("datasetFilename", dataset.getOriginalFilename());
        response.put("madmpFilename", madmp.getOriginalFilename());
        response.put("datasetSize", dataset.getSize());
        response.put("madmpSize", madmp.getSize());
        response.put("csvColumns", csvColumns);

        response.put("csvColumns", csvColumns);


        String matchesJson = aiService.matchColumns(
                objectMapper.writeValueAsString(csvColumns),
                payloadSchema.toString()
        );

        JsonNode columnMatches = objectMapper.readTree(matchesJson);

        response.put("columnMatches", columnMatches);


        return response;


    }
}
