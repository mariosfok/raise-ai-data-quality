
package raise_data_quality.evaluation;

import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

@Service
public class EvaluationService {

    private static final int BATCH_SIZE = 100;

    private final EvaluationFindingMapper findingMapper;

    public EvaluationService(EvaluationFindingMapper findingMapper) {
        this.findingMapper = findingMapper;
    }

    public EvaluationResult evaluate(
            GroundTruth groundTruth,
            Map<String, Object> analysisResponse,
            int totalRows,
            long executionTimeMs
    ) {

        if (groundTruth == null) {
            throw new IllegalArgumentException("Ground truth is required.");
        }

        if (analysisResponse == null) {
            throw new IllegalArgumentException("Analysis response is required.");
        }

        if (totalRows < 0) {
            throw new IllegalArgumentException(
                    "Total rows cannot be negative."
            );
        }

        if (executionTimeMs < 0) {
            throw new IllegalArgumentException(
                    "Execution time cannot be negative."
            );
        }

        // 1. Get the expected findings from the ground truth.
        Set<GroundTruth.FindingIdentifier> expected =
                new HashSet<>(groundTruth.expectedFindings());

        // 2. Extract the findings detected by the AI.
        Set<GroundTruth.FindingIdentifier> predicted =
                findingMapper.extractAiFindings(
                        analysisResponse,
                        totalRows,
                        BATCH_SIZE
                );

        // 3. Calculate evaluation metrics.
        EvaluationMetrics metrics = EvaluationMetrics.calculate(
                expected,
                predicted
        );

        // 4. Create the evaluation result.
        return new EvaluationResult(
                groundTruth.datasetName(),
                predicted.size(),
                metrics,
                executionTimeMs
        );
    }

    public EvaluationResult evaluateAgent(
            GroundTruth groundTruth,
            Map<String, Object> assessmentResponse,
            int totalRows,
            long executionTimeMs
    ) {
        if (groundTruth == null) {
            throw new IllegalArgumentException("Ground truth is required.");
        }
        if (assessmentResponse == null) {
            throw new IllegalArgumentException("Assessment response is required.");
        }
        if (totalRows < 0) {
            throw new IllegalArgumentException("Total rows cannot be negative.");
        }
        if (executionTimeMs < 0) {
            throw new IllegalArgumentException("Execution time cannot be negative.");
        }

        Set<GroundTruth.FindingIdentifier> expected =
                new HashSet<>(groundTruth.expectedFindings());

        Set<GroundTruth.FindingIdentifier> predicted =
                findingMapper.extractAgentFindings(
                        assessmentResponse,
                        totalRows,
                        BATCH_SIZE
                );

        EvaluationMetrics metrics = EvaluationMetrics.calculate(expected, predicted);

        return new EvaluationResult(
                groundTruth.datasetName(),
                predicted.size(),
                metrics,
                executionTimeMs
        );
    }
}
