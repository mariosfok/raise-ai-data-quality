
package raise_data_quality.evaluation;

public record EvaluationResult(
        String datasetName,
        int totalPredictedFindings,
        EvaluationMetrics metrics,
        long executionTimeMs
) {

    public EvaluationResult {
        if (datasetName == null || datasetName.isBlank()) {
            throw new IllegalArgumentException("Dataset name is required.");
        }

        if (totalPredictedFindings < 0) {
            throw new IllegalArgumentException(
                    "Total predicted findings cannot be negative."
            );
        }

        if (metrics == null) {
            throw new IllegalArgumentException("Metrics are required.");
        }

        if (executionTimeMs < 0) {
            throw new IllegalArgumentException(
                    "Execution time cannot be negative."
            );
        }
    }
}
