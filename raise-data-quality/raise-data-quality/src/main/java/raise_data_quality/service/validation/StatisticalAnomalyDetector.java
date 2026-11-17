
package raise_data_quality.service.validation;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Component
public class StatisticalAnomalyDetector {

    private static final int MIN_VALUES = 10;
    private static final double IQR_MULTIPLIER = 1.5;
    private static final double MODIFIED_Z_THRESHOLD = 3.5;
    private static final double MAD_CONSTANT = 0.6745;

    public record NumericSample(
            String value,
            double number,
            int batch
    ) {}

    public record Anomaly(
            String value,
            int batch,
            String method,
            String explanation,
            String severity
    ) {}

    public List<Anomaly> detect(List<NumericSample> samples) {

        if (samples == null || samples.size() < MIN_VALUES) {
            return List.of();
        }

        List<Double> sorted = samples.stream()
                .map(NumericSample::number)
                .sorted()
                .toList();

        double q1 = percentile(sorted, 0.25);
        double q3 = percentile(sorted, 0.75);
        double iqr = q3 - q1;

        double median = percentile(sorted, 0.50);

        List<Double> deviations = sorted.stream()
                .map(value -> Math.abs(value - median))
                .sorted()
                .toList();

        double mad = percentile(deviations, 0.50);

        double lowerBound = q1 - IQR_MULTIPLIER * iqr;
        double upperBound = q3 + IQR_MULTIPLIER * iqr;

        List<Anomaly> anomalies = new ArrayList<>();

        for (NumericSample sample : samples) {

            double value = sample.number();

            boolean iqrOutlier = iqr > 0
                    && (value < lowerBound || value > upperBound);

            double modifiedZScore = mad > 0
                    ? MAD_CONSTANT * (value - median) / mad
                    : 0;

            boolean modifiedZOutlier = mad > 0
                    && Math.abs(modifiedZScore) > MODIFIED_Z_THRESHOLD;

            if (!iqrOutlier && !modifiedZOutlier) {
                continue;
            }

            Set<String> methods = new LinkedHashSet<>();

            if (iqrOutlier) {
                methods.add("IQR");
            }

            if (modifiedZOutlier) {
                methods.add("Modified Z-score");
            }

            String methodDescription = String.join(
                    " and ", methods
            );

            String explanation = buildExplanation(
                    value,
                    median,
                    lowerBound,
                    upperBound,
                    modifiedZScore,
                    mad > 0,
                    methods
            );

            // Severity is based on agreement between the two methods.
            // This is an application heuristic, not a universal
            // statistical severity classification.
            String severity = methods.size() == 2
                    ? "high"
                    : "medium";

            anomalies.add(new Anomaly(
                    sample.value(),
                    sample.batch(),
                    methodDescription,
                    explanation,
                    severity
            ));
        }

        return anomalies;
    }

    private String buildExplanation(
            double value,
            double median,
            double lowerBound,
            double upperBound,
            double modifiedZScore,
            boolean hasValidMad,
            Set<String> methods
    ) {

        StringBuilder explanation = new StringBuilder();

        explanation.append("The value ")
                .append(value)
                .append(" was identified as a potential statistical outlier using ")
                .append(String.join(" and ", methods))
                .append(". ");

        if (methods.contains("IQR")) {

            explanation.append("It falls outside the IQR boundaries [")
                    .append(lowerBound)
                    .append(", ")
                    .append(upperBound)
                    .append("]. ");
        }

        if (methods.contains("Modified Z-score")) {

            explanation.append("Its Modified Z-score is ")
                    .append(modifiedZScore)
                    .append(", exceeding the threshold of ")
                    .append(MODIFIED_Z_THRESHOLD)
                    .append(". ");
        }

        explanation.append("The column median is ")
                .append(median)
                .append(". ");

        explanation.append(
                "This value may represent an unusual observation, "
                        + "but it is not necessarily an incorrect measurement. "
                        + "Further investigation is recommended."
        );

        return explanation.toString();
    }

    private double percentile(
            List<Double> sorted,
            double percentile
    ) {

        int size = sorted.size();

        if (size == 1) {
            return sorted.get(0);
        }

        double position = percentile * (size - 1);

        int lowerIndex = (int) Math.floor(position);
        int upperIndex = (int) Math.ceil(position);

        if (lowerIndex == upperIndex) {
            return sorted.get(lowerIndex);
        }

        double fraction = position - lowerIndex;

        return sorted.get(lowerIndex)
                + fraction * (
                sorted.get(upperIndex) - sorted.get(lowerIndex)
        );
    }
}
