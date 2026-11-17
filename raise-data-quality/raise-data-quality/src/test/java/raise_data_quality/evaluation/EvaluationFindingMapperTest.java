
package raise_data_quality.evaluation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EvaluationFindingMapperTest {

    private final EvaluationFindingMapper mapper =
            new EvaluationFindingMapper();

    @Test
    void shouldMapRowToCorrectBatch() {

        Map<String, Object> response = Map.of(
                "analysis", Map.of(
                        "findings", Map.of(
                                "plausibility", List.of(
                                        Map.of(
                                                "source", "ai",
                                                "row", 1500,
                                                "column", "SepalLengthCm"
                                        )
                                )
                        )
                )
        );

        var result = mapper.extractAiFindings(
                response, 2500, 1000
        );

        var expected = Set.of(
                new GroundTruth.FindingIdentifier(
                        "plausibility",
                        "SepalLengthCm",
                        2
                )
        );

        assertEquals(expected, result);
    }

    @Test
    void shouldIgnoreJavaFindings() {

        Map<String, Object> response = Map.of(
                "analysis", Map.of(
                        "findings", Map.of(
                                "plausibility", List.of(
                                        Map.of(
                                                "source", "java",
                                                "row", 100,
                                                "column", "SepalLengthCm"
                                        )
                                )
                        )
                )
        );

        var result = mapper.extractAiFindings(
                response, 150, 1000
        );

        assertEquals(Set.of(), result);
    }

    @Test
    void shouldIgnoreNonEvaluatedDimensions() {

        Map<String, Object> response = Map.of(
                "analysis", Map.of(
                        "findings", Map.of(
                                "validity", List.of(
                                        Map.of(
                                                "source", "ai",
                                                "row", 10,
                                                "column", "SepalLengthCm"
                                        )
                                )
                        )
                )
        );

        var result = mapper.extractAiFindings(
                response, 150, 100
        );

        assertEquals(Set.of(), result);
    }

    @Test
    void shouldMapWholeColumnFindingToAllBatches() {

        Map<String, Object> response = Map.of(
                "analysis", Map.of(
                        "findings", Map.of(
                                "consistency", List.of(
                                        Map.of(
                                                "source", "ai",
                                                "row", 0,
                                                "column", "Species"
                                        )
                                )
                        )
                )
        );

        var result = mapper.extractAiFindings(
                response, 2500, 100
        );

        var expected = Set.of(
                new GroundTruth.FindingIdentifier("consistency", "Species", 1),
                new GroundTruth.FindingIdentifier("consistency", "Species", 2),
                new GroundTruth.FindingIdentifier("consistency", "Species", 3)
        );

        assertEquals(expected, result);
    }
}
