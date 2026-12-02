
package raise_data_quality.evaluation;

import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public class EvaluationFindingMapper {

    private static final Set<String> EVALUATED_DIMENSIONS =
            Set.of("consistency", "plausibility");

    private static final Set<String> ALL_DIMENSIONS =
            Set.of("completeness", "validity", "uniqueness", "consistency", "plausibility", "privacy");

    private final ObjectMapper objectMapper;

    public EvaluationFindingMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Set<GroundTruth.FindingIdentifier> extractAiFindings(
            Map<String, Object> response,
            int totalRows,
            int batchSize
    ) {
        if (response == null || totalRows < 1 || batchSize < 1) {
            throw new IllegalArgumentException(
                    "Response, total rows and batch size must be valid."
            );
        }

        Map<?, ?> groupedFindings =
                asMap(response.get("findings"));

        Set<GroundTruth.FindingIdentifier> results =
                new LinkedHashSet<>();

        int totalBatches = (int) Math.ceil(
                (double) totalRows / batchSize
        );

        for (Map.Entry<?, ?> category : groupedFindings.entrySet()) {

            String dimension = String.valueOf(category.getKey())
                    .toLowerCase(Locale.ROOT);

            if (!EVALUATED_DIMENSIONS.contains(dimension)) {
                continue;
            }

            if (!(category.getValue() instanceof List<?> findings)) {
                continue;
            }

            for (Object item : findings) {

                Map<?, ?> finding = asMap(item);

                if (finding.isEmpty()) {
                    continue;
                }

                if (!"ai".equals(
                        String.valueOf(finding.get("checkType")))) {
                    continue;
                }

                Object columnValue = finding.get("column");

                if (!(columnValue instanceof String column)
                        || column.isBlank()) {
                    continue;
                }

                if (!(finding.get("batches") instanceof List<?> batches)) {
                    continue;
                }

                for (Object batchValue : batches) {

                    if (!(batchValue instanceof Number number)) {
                        continue;
                    }

                    int batch = number.intValue();

                    if (batch < 1 || batch > totalBatches) {
                        continue;
                    }

                    results.add(
                            new GroundTruth.FindingIdentifier(
                                    dimension,
                                    column,
                                    batch
                            )
                    );
                }
            }
        }

        return results;
    }

    /**
     * Extracts FindingIdentifiers from the Python AI Agent's /assess response,
     * converting 1-based row numbers into 1-based batch numbers.
     */
    public Set<GroundTruth.FindingIdentifier> extractAgentFindings(
            Map<String, Object> assessmentResponse,
            int totalRows,
            int batchSize
    ) {
        if (assessmentResponse == null || totalRows < 1 || batchSize < 1) {
            throw new IllegalArgumentException(
                    "Response, total rows and batch size must be valid."
            );
        }

        Set<GroundTruth.FindingIdentifier> results = new LinkedHashSet<>();
        if (!(assessmentResponse.get("findings") instanceof List<?> findings)) {
            return results;
        }

        int totalBatches = (int) Math.ceil((double) totalRows / batchSize);

        for (Object item : findings) {
            Map<?, ?> finding = asMap(item);
            if (finding.isEmpty()) {
                continue;
            }

            String dimension = String.valueOf(finding.get("dimension"))
                    .toLowerCase(Locale.ROOT);
            if (!ALL_DIMENSIONS.contains(dimension)) {
                continue;
            }

            Object columnValue = finding.get("column");
            if (!(columnValue instanceof String column) || column.isBlank()) {
                continue;
            }

            boolean addedBatch = false;
            if (finding.get("rows") instanceof List<?> rows) {
                for (Object rowObj : rows) {
                    if (!(rowObj instanceof Number rowNum)) {
                        continue;
                    }
                    int row = rowNum.intValue();
                    if (row < 1 || row > totalRows) {
                        continue;
                    }
                    int batch = ((row - 1) / batchSize) + 1;
                    if (batch >= 1 && batch <= totalBatches) {
                        results.add(new GroundTruth.FindingIdentifier(dimension, column, batch));
                        addedBatch = true;
                    }
                }
            }

            if (!addedBatch) {
                results.add(new GroundTruth.FindingIdentifier(dimension, column, 1));
            }
        }

        return results;
    }

    private Map<?, ?> asMap(Object value) {

        if (value instanceof Map<?, ?> map) {
            return map;
        }

        if (value == null) {
            return Map.of();
        }

        return objectMapper.convertValue(value, Map.class);
    }
}
