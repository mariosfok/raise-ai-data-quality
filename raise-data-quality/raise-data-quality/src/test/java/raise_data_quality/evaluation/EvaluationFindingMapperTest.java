package raise_data_quality.evaluation;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EvaluationFindingMapperTest {

    private final EvaluationFindingMapper mapper =
            new EvaluationFindingMapper(new ObjectMapper());

    @Test
    void shouldExtractAiFindingsFromBatches() {
        Map<String, Object> response = Map.of(
                "findings", Map.of(
                        "plausibility", List.of(
                                Map.of(
                                        "checkType", "ai",
                                        "column", "SepalLengthCm",
                                        "batches", List.of(2)
                                )
                        )
                )
        );

        var result = mapper.extractAiFindings(response, 250, 100);

        var expected = Set.of(
                new GroundTruth.FindingIdentifier("plausibility", "SepalLengthCm", 2)
        );
        assertEquals(expected, result);
    }

    @Test
    void shouldIgnoreDeterministicFindings() {
        Map<String, Object> response = Map.of(
                "findings", Map.of(
                        "plausibility", List.of(
                                Map.of(
                                        "checkType", "deterministic",
                                        "column", "SepalLengthCm",
                                        "batches", List.of(1)
                                )
                        )
                )
        );

        var result = mapper.extractAiFindings(response, 150, 100);
        assertEquals(Set.of(), result);
    }

    @Test
    void shouldIgnoreNonEvaluatedDimensionsForClassicPipeline() {
        Map<String, Object> response = Map.of(
                "findings", Map.of(
                        "validity", List.of(
                                Map.of(
                                        "checkType", "ai",
                                        "column", "SepalLengthCm",
                                        "batches", List.of(1)
                                )
                        )
                )
        );

        var result = mapper.extractAiFindings(response, 150, 100);
        assertEquals(Set.of(), result);
    }

    @Test
    void shouldMapAgentRowsToBatches() {
        Map<String, Object> agentAssessment = Map.of(
                "findings", List.of(
                        Map.of(
                                "dimension", "completeness",
                                "column", "age",
                                "rows", List.of(2, 105)
                        ),
                        Map.of(
                                "dimension", "plausibility",
                                "column", "salary",
                                "rows", List.of(250)
                        )
                )
        );

        var result = mapper.extractAgentFindings(agentAssessment, 250, 100);

        var expected = Set.of(
                new GroundTruth.FindingIdentifier("completeness", "age", 1),
                new GroundTruth.FindingIdentifier("completeness", "age", 2),
                new GroundTruth.FindingIdentifier("plausibility", "salary", 3)
        );
        assertEquals(expected, result);
    }
}
