
package raise_data_quality.evaluation;

import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public class EvaluationFindingMapper {

    private static final Set<String> EVALUATED_DIMENSIONS =
            Set.of("consistency", "plausibility");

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

        // The actual response contains "findings" directly.
        Map<?, ?> groupedFindings = asMap(response.get("findings"));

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

                if (!(item instanceof Map<?, ?> finding)) {
                    continue;
                }

                // Evaluate AI findings only.
                if (!"ai".equals(finding.get("checkType"))) {
                    continue;
                }

                Object columnValue = finding.get("column");

                if (!(columnValue instanceof String column)
                        || column.isBlank()) {
                    continue;
                }

                // The actual response provides batch numbers directly.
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

    private Map<?, ?> asMap(Object value) {
        if (value instanceof Map<?, ?> map) {
            return map;
        }

        return Map.of();
    }
}
