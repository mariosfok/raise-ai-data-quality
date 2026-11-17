
package raise_data_quality.evaluation;

import java.util.List;

//describes the problems known in advance to exist in a dataset.

public record GroundTruth(
        String datasetName,
        List<FindingIdentifier> expectedFindings
) {

    public GroundTruth {
        if (datasetName == null || datasetName.isBlank()) {
            throw new IllegalArgumentException("Dataset name is required.");
        }

        if (expectedFindings == null) {
            throw new IllegalArgumentException("Expected findings are required.");
        }

        expectedFindings = List.copyOf(expectedFindings);
    }

    /**
     * Identifies one expected problem in a specific batch.
     */
    public record FindingIdentifier(
            String dimension,
            String column,
            int batch
    ) {

        public FindingIdentifier {
            if (dimension == null || dimension.isBlank()) {
                throw new IllegalArgumentException("Dimension is required.");
            }

            if (column == null || column.isBlank()) {
                throw new IllegalArgumentException("Column is required.");
            }

            if (batch < 1) {
                throw new IllegalArgumentException("Batch must be at least 1.");
            }

            dimension = dimension.toLowerCase();
        }
    }
}
