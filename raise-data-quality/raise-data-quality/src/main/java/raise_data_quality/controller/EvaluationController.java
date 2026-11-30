package raise_data_quality.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.evaluation.EvaluationResult;
import raise_data_quality.evaluation.EvaluationService;
import raise_data_quality.evaluation.GroundTruth;
import raise_data_quality.service.AiAgentService;
import raise_data_quality.service.AiAnalysisService;

import java.util.Map;

@RestController
@RequestMapping("/api/evaluation")
public class EvaluationController {

    private final AiAnalysisService aiAnalysisService;
    private final AiAgentService aiAgentService;
    private final EvaluationService evaluationService;

    public EvaluationController(
            AiAnalysisService aiAnalysisService,
            AiAgentService aiAgentService,
            EvaluationService evaluationService
    ) {
        this.aiAnalysisService = aiAnalysisService;
        this.aiAgentService = aiAgentService;
        this.evaluationService = evaluationService;
    }

    @PostMapping(value = "/run", consumes = "multipart/form-data")
    public EvaluationResult runEvaluation(
            @RequestParam("dataset") MultipartFile datasetFile,
            @RequestPart("groundTruth") GroundTruth groundTruth,
            @RequestParam(value = "metadata", required = false) MultipartFile metadataFile,
            @RequestParam(value = "madmp", required = false) MultipartFile madmpFile
    ) throws Exception {

        long startTime = System.nanoTime();

        Map<String, Object> analysisResponse =
                aiAnalysisService.analyze(
                        datasetFile,
                        metadataFile,
                        madmpFile
                );

        long executionTimeMs = (System.nanoTime() - startTime) / 1_000_000;
        int totalRows = ((Number) analysisResponse.get("totalRows")).intValue();

        return evaluationService.evaluate(
                groundTruth,
                analysisResponse,
                totalRows,
                executionTimeMs
        );
    }

    /**
     * Evaluates the autonomous Python AI Agent (/assess) against a GroundTruth.
     * Set includeJavaHints=false to benchmark the agent alone, or true for hybrid mode.
     */
    @PostMapping(value = "/run-agent", consumes = "multipart/form-data")
    public EvaluationResult runAgentEvaluation(
            @RequestParam("dataset") MultipartFile datasetFile,
            @RequestPart("groundTruth") GroundTruth groundTruth,
            @RequestParam(value = "metadata", required = false) MultipartFile metadataFile,
            @RequestParam(value = "madmp", required = false) MultipartFile madmpFile,
            @RequestParam(value = "includeJavaHints", defaultValue = "false") boolean includeJavaHints
    ) {
        long startTime = System.nanoTime();

        Map<String, Object> uploaded = aiAgentService.uploadDataset(datasetFile, metadataFile, madmpFile);
        String sessionId = String.valueOf(uploaded.get("sessionId"));
        int totalRows = ((Number) uploaded.get("rowCount")).intValue();

        try {
            Map<String, Object> assessment = aiAgentService.assess(sessionId, includeJavaHints);
            long executionTimeMs = (System.nanoTime() - startTime) / 1_000_000;

            return evaluationService.evaluateAgent(
                    groundTruth,
                    assessment,
                    totalRows,
                    executionTimeMs
            );
        } finally {
            try {
                aiAgentService.deleteDataset(sessionId);
            } catch (RuntimeException ignored) {
                // Best-effort cleanup of evaluation session.
            }
        }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Object> badRequest(IllegalArgumentException e) {
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler({IllegalStateException.class, RestClientException.class})
    public ResponseEntity<Object> agentError(Exception e) {
        return ResponseEntity
                .status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", "AI Agent evaluation failed: " + e.getMessage()));
    }
}
