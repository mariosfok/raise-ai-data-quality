
package raise_data_quality.evaluation;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EvaluationMetricsTest {

    @Test
    void shouldReturnPerfectScoresWhenAllFindingsAreCorrect() {
        var finding1 = new GroundTruth.FindingIdentifier(
                "plausibility", "SepalLengthCm", 1
        );

        var finding2 = new GroundTruth.FindingIdentifier(
                "consistency", "PetalLengthCm", 2
        );

        var expected = Set.of(finding1, finding2);
        var predicted = Set.of(finding1, finding2);

        var result = EvaluationMetrics.calculate(expected, predicted);

        assertEquals(2, result.truePositives());
        assertEquals(0, result.falsePositives());
        assertEquals(0, result.falseNegatives());
        assertEquals(1.0, result.precision());
        assertEquals(1.0, result.recall());
        assertEquals(1.0, result.f1Score());
    }

    @Test
    void shouldCalculateFalseNegativesWhenFindingsAreMissed() {
        var finding1 = new GroundTruth.FindingIdentifier(
                "plausibility", "SepalLengthCm", 1
        );

        var finding2 = new GroundTruth.FindingIdentifier(
                "consistency", "PetalLengthCm", 2
        );

        var expected = Set.of(finding1, finding2);
        var predicted = Set.of(finding1);

        var result = EvaluationMetrics.calculate(expected, predicted);

        assertEquals(1, result.truePositives());
        assertEquals(0, result.falsePositives());
        assertEquals(1, result.falseNegatives());
        assertEquals(1.0, result.precision());
        assertEquals(0.5, result.recall());
        assertEquals(2.0 / 3.0, result.f1Score(), 0.0001);
    }

    @Test
    void shouldCalculateFalsePositivesWhenExtraFindingsAreDetected() {
        var finding1 = new GroundTruth.FindingIdentifier(
                "plausibility", "SepalLengthCm", 1
        );

        var finding2 = new GroundTruth.FindingIdentifier(
                "consistency", "PetalLengthCm", 2
        );

        var expected = Set.of(finding1);
        var predicted = Set.of(finding1, finding2);

        var result = EvaluationMetrics.calculate(expected, predicted);

        assertEquals(1, result.truePositives());
        assertEquals(1, result.falsePositives());
        assertEquals(0, result.falseNegatives());
        assertEquals(0.5, result.precision());
        assertEquals(1.0, result.recall());
        assertEquals(2.0 / 3.0, result.f1Score(), 0.0001);
    }

    @Test
    void shouldReturnZeroScoresWhenBothSetsAreEmpty() {
        var result = EvaluationMetrics.calculate(
                Set.of(),
                Set.of()
        );

        assertEquals(0, result.truePositives());
        assertEquals(0, result.falsePositives());
        assertEquals(0, result.falseNegatives());
        assertEquals(0.0, result.precision());
        assertEquals(0.0, result.recall());
        assertEquals(0.0, result.f1Score());
    }
}
