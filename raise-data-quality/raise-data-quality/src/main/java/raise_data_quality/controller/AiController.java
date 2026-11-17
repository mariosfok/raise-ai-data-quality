
package raise_data_quality.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.service.AiAnalysisService;

import java.util.Map;

@RestController
@RequestMapping("/api/ai")
public class AiController {

    private final AiAnalysisService aiAnalysisService;

    public AiController(AiAnalysisService aiAnalysisService) {
        this.aiAnalysisService = aiAnalysisService;
    }

    @PostMapping(value = "/analyze", consumes = "multipart/form-data")
    public Map<String, Object> analyze(
            @RequestParam("dataset") MultipartFile datasetFile,
            @RequestParam(value = "metadata", required = false)
            MultipartFile metadataFile,
            @RequestParam(value = "madmp", required = false)
            MultipartFile madmpFile
    ) throws Exception {

        return aiAnalysisService.analyze(
                datasetFile,
                metadataFile,
                madmpFile
        );
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Object> badRequest(
            IllegalArgumentException e
    ) {
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler({
            IllegalStateException.class,
            RestClientException.class
    })
    public ResponseEntity<Object> aiError(Exception e) {
        return ResponseEntity
                .status(HttpStatus.BAD_GATEWAY)
                .body(Map.of(
                        "error",
                        "The AI server failed or is not reachable: "
                                + e.getMessage()
                ));
    }
}
