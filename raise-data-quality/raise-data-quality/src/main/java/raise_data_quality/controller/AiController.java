
package raise_data_quality.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import raise_data_quality.service.AiService;

import java.util.Map;

@RestController
@RequestMapping("/api/ai")
public class AiController {

    private final AiService aiService;

    public AiController(AiService aiService) {
        this.aiService = aiService;
    }

    @PostMapping("/analyze")
    public Map<String, String> analyze(
            @RequestBody Map<String, String> request) {

        String csvContent = request.get("csvContent");
        String result = aiService.analyzeCsv(csvContent);

        return Map.of("analysis", result);
    }
}
