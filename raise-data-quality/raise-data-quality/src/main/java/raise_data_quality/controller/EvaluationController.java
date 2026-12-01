package raise_data_quality.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.dto.ApiErrorResponse;
import raise_data_quality.evaluation.EvaluationResult;
import raise_data_quality.evaluation.EvaluationService;
import raise_data_quality.evaluation.GroundTruth;
import raise_data_quality.service.AiAgentService;
import raise_data_quality.service.AiAnalysisService;
import raise_data_quality.service.analyst.PythonAgentException;
import raise_data_quality.service.analyst.SessionExpiredException;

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
     */
    @PostMapping(value = "/run-agent", consumes = "multipart/form-data")
    public EvaluationResult runAgentEvaluation(
            @RequestParam("dataset") MultipartFile datasetFile,
            @RequestPart("groundTruth") GroundTruth groundTruth,
            @RequestParam(value = "metadata", required = false) MultipartFile metadataFile,
            @RequestParam(value = "madmp", required = false) MultipartFile madmpFile
    ) {
        long startTime = System.nanoTime();

        Map<String, Object> uploaded = aiAgentService.uploadDataset(datasetFile, metadataFile, madmpFile);
        String sessionId = String.valueOf(uploaded.get("sessionId"));
        int totalRows = ((Number) uploaded.get("rowCount")).intValue();

        try {
            Map<String, Object> assessment = aiAgentService.assessAsMap(sessionId);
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

    @ExceptionHandler(SessionExpiredException.class)
    public ResponseEntity<ApiErrorResponse> sessionExpired(SessionExpiredException e) {
        return ResponseEntity
                .status(HttpStatus.GONE)
                .body(new ApiErrorResponse("SESSION_EXPIRED", e.getMessage(), "spring-boot", false));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorResponse> badRequest(IllegalArgumentException e) {
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(new ApiErrorResponse("INVALID_REQUEST", e.getMessage(), "spring-boot", false));
    }

    @ExceptionHandler(PythonAgentException.class)
    public ResponseEntity<ApiErrorResponse> pythonAgentError(PythonAgentException e) {
        return ResponseEntity
                .status(e.getHttpStatus())
                .body(new ApiErrorResponse(e.getErrorCode(), e.getMessage(), e.getSource(), e.isRetryable()));
    }

    @ExceptionHandler({IllegalStateException.class, RestClientException.class})
    public ResponseEntity<ApiErrorResponse> agentError(Exception e) {
        return ResponseEntity
                .status(HttpStatus.BAD_GATEWAY)
                .body(new ApiErrorResponse("AI_AGENT_ERROR", "AI Agent evaluation failed: " + e.getMessage(), "spring-boot", true));
    }
}
