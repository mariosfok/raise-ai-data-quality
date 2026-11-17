
package raise_data_quality.evaluation;

import java.util.List;

public record EvaluationReport(
        List<EvaluationResult> results
) {

    public EvaluationReport {
        if (results == null) {
            throw new IllegalArgumentException(
                    "Evaluation results are required."
            );
        }

        if (results.stream().anyMatch(result -> result == null)) {
            throw new IllegalArgumentException(
                    "Evaluation results cannot contain null values."
            );
        }

        results = List.copyOf(results);
    }

    public int totalDatasets() {
        return results.size();
    }

    public int totalTruePositives() {
        return results.stream()
                .mapToInt(result -> result.metrics().truePositives())
                .sum();
    }

    public int totalFalsePositives() {
        return results.stream()
                .mapToInt(result -> result.metrics().falsePositives())
                .sum();
    }

    public int totalFalseNegatives() {
        return results.stream()
                .mapToInt(result -> result.metrics().falseNegatives())
                .sum();
    }

    public EvaluationMetrics overallMetrics() {
        int truePositives = totalTruePositives();
        int falsePositives = totalFalsePositives();
        int falseNegatives = totalFalseNegatives();

        double precision = divide(
                truePositives,
                truePositives + falsePositives
        );

        double recall = divide(
                truePositives,
                truePositives + falseNegatives
        );

        double f1Score = divide(
                2.0 * precision * recall,
                precision + recall
        );

        return new EvaluationMetrics(
                truePositives,
                falsePositives,
                falseNegatives,
                precision,
                recall,
                f1Score
        );
    }

    private double divide(double numerator, double denominator) {
        if (denominator == 0) {
            return 0.0;
        }

        return numerator / denominator;
    }
}
