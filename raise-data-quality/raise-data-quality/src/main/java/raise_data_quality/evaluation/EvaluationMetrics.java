
package raise_data_quality.evaluation;

import java.util.HashSet;
import java.util.Set;

//This will calculate the AI's performance.

public record EvaluationMetrics(
        int truePositives,
        int falsePositives,
        int falseNegatives,
        double precision,
        double recall,
        double f1Score
) {

    public static EvaluationMetrics calculate(
            Set<GroundTruth.FindingIdentifier> expected,
            Set<GroundTruth.FindingIdentifier> predicted
    ) {

        if (expected == null || predicted == null) {
            throw new IllegalArgumentException(
                    "Expected and predicted findings are required."
            );
        }

        Set<GroundTruth.FindingIdentifier> truePositivesSet =
                new HashSet<>(expected);

        truePositivesSet.retainAll(predicted);

        int truePositives = truePositivesSet.size();

        Set<GroundTruth.FindingIdentifier> falsePositivesSet =
                new HashSet<>(predicted);

        falsePositivesSet.removeAll(expected);

        int falsePositives = falsePositivesSet.size();

        Set<GroundTruth.FindingIdentifier> falseNegativesSet =
                new HashSet<>(expected);

        falseNegativesSet.removeAll(predicted);

        int falseNegatives = falseNegativesSet.size();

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

    private static double divide(double numerator, double denominator) {
        if (denominator == 0) {
            return 0.0;
        }

        return numerator / denominator;
    }
}
