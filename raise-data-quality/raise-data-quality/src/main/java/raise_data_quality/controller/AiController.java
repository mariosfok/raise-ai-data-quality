package raise_data_quality.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import raise_data_quality.service.AiService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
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
            @RequestBody Map<String, String> request) {

        String csvContent = request.get("csvContent");
        String result = aiService.analyzeCsv(csvContent);

        Map<String, Object> response = new LinkedHashMap<>();

        if (result == null || result.isBlank()) {
            response.put("analysis", "");
            response.put("parsed", false);
            return response;
        }

        try {
            JsonNode parsed = objectMapper.readTree(result);
            if (parsed.isObject()) {
                response.putAll(objectMapper.convertValue(parsed, Map.class));
                response.put("parsed", true);
                return response;
            }
        } catch (Exception ignored) {
            // The AI may return plain text; keep it usable for React.
        }

        response.put("analysis", result);
        response.put("parsed", false);
        return response;
    }
}
