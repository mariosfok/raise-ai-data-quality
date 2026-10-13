package raise_data_quality.controller;


import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import raise_data_quality.service.DataQualityService;

import java.util.Map;

@RestController
@RequestMapping("/api/data-quality")
public class DataQualityController {

    private final DataQualityService dataQualityService;

    public DataQualityController(DataQualityService dataQualityService) {
        this.dataQualityService = dataQualityService;
    }

    @PostMapping("/completeness")
    public Map<String, Double> calculateCompleteness(
            @RequestBody Map<String, String> request) {

        String csvContent = request.get("csvContent");

        double completeness =
                dataQualityService.calculateCompleteness(csvContent);

        return Map.of("completeness", completeness);
    }

    public double calculateUniqueness(String csvContent) {

        String[] lines = csvContent.split("\\R");

        if (lines.length < 2) {
            throw new IllegalArgumentException(
                    "The CSV must contain a header and data rows."
            );
        }

        String[] headers = lines[0].split(",", -1);
        List<Integer> measuredColumns = new ArrayList<>();

        for (int i = 0; i < headers.length; i++) {
            if (!isIdentifierColumn(headers[i])) {
                measuredColumns.add(i);
            }
        }

        // If every column is an identifier, compare all columns.
        if (measuredColumns.isEmpty()) {
            for (int i = 0; i < headers.length; i++) {
                measuredColumns.add(i);
            }
        }

        List<List<String>> rows = new ArrayList<>();

        for (int i = 1; i < lines.length; i++) {

            if (lines[i].isBlank()) {
                continue;
            }

            String[] values = lines[i].split(",", -1);
            List<String> comparableValues = new ArrayList<>();

            for (int column : measuredColumns) {
                if (column < values.length) {
                    comparableValues.add(values[column]);
                } else {
                    comparableValues.add("");
                }
            }

            rows.add(comparableValues);
        }

        int rowCount = rows.size();

        if (rowCount == 0) {
            throw new IllegalArgumentException(
                    "The CSV contains no data rows."
            );
        }

        Map<List<String>, Integer> frequencies = new HashMap<>();

        for (List<String> row : rows) {
            frequencies.merge(row, 1, Integer::sum);
        }

        int duplicateRows = 0;

        for (int frequency : frequencies.values()) {
            if (frequency > 1) {
                duplicateRows += frequency;
            }
        }

        return 100.0 * (rowCount - duplicateRows) / rowCount;
    }

    private boolean isIdentifierColumn(String header) {

        String name = header.trim().toLowerCase(Locale.ROOT);

        return name.equals("id")
                || name.equals("uuid")
                || name.equals("guid")
                || name.equals("key")
                || name.endsWith("_id")
                || name.endsWith("_uuid")
                || name.endsWith("_guid")
                || name.endsWith("_key");
    }

}
