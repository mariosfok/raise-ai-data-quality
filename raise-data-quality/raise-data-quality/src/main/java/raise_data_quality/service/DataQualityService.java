
package raise_data_quality.service;

import org.springframework.stereotype.Service;

@Service
public class DataQualityService {

    public double calculateCompleteness(String csvContent) {

        String[] lines = csvContent.split("\\R");

        if (lines.length < 2) {
            throw new IllegalArgumentException(
                    "The CSV must contain a header and at least one data row."
            );
        }

        String[] headers = lines[0].split(",", -1);
        int columnCount = headers.length;
        int totalCells = 0;
        int missingCells = 0;

        for (int i = 1; i < lines.length; i++) {

            if (lines[i].isBlank()) {
                continue;
            }

            String[] values = lines[i].split(",", -1);

            for (int j = 0; j < columnCount; j++) {

                totalCells++;

                if (j >= values.length || values[j].isBlank()) {
                    missingCells++;
                }
            }
        }

        if (totalCells == 0) {
            throw new IllegalArgumentException(
                    "The CSV contains no data rows."
            );
        }

        return 100.0 * (totalCells - missingCells) / totalCells;
    }
}
