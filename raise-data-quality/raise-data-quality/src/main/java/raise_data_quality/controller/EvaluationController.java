
package raise_data_quality.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.evaluation.EvaluationResult;
import raise_data_quality.evaluation.EvaluationService;
import raise_data_quality.evaluation.GroundTruth;
import raise_data_quality.service.AiAnalysisService;

import java.util.Map;

@RestController
@RequestMapping("/api/evaluation")
public class EvaluationController {

    private final AiAnalysisService aiAnalysisService;
    private final EvaluationService evaluationService;

    public EvaluationController(
            AiAnalysisService aiAnalysisService,
            EvaluationService evaluationService
    ) {
        this.aiAnalysisService = aiAnalysisService;
        this.evaluationService = evaluationService;
    }

    @PostMapping(value = "/run", consumes = "multipart/form-data")
    public EvaluationResult runEvaluation(
            @RequestParam("dataset") MultipartFile datasetFile,

            @RequestPart("groundTruth")
            GroundTruth groundTruth,

            @RequestParam(value = "metadata", required = false)
            MultipartFile metadataFile,

            @RequestParam(value = "madmp", required = false)
            MultipartFile madmpFile
    ) throws Exception {

        long startTime = System.nanoTime();

        Map<String, Object> analysisResponse =
                aiAnalysisService.analyze(
                        datasetFile,
                        metadataFile,
                        madmpFile
                );

        long executionTimeMs =
                (System.nanoTime() - startTime) / 1_000_000;

        int totalRows = ((Number) analysisResponse.get("totalRows"))
                .intValue();

        return evaluationService.evaluate(
                groundTruth,
                analysisResponse,
                totalRows,
                executionTimeMs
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
}
