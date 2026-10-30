package raise_data_quality.quality;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;


public record CsvTable(List<String> header, List<List<String>> rows) {
    private static final Pattern NUMBER_PATTERN =
            Pattern.compile("[+-]?(?:\\d+(?:[.,]\\d*)?|[.,]\\d+)(?:[eE][+-]?\\d+)?");

    public CsvTable {
        header = List.copyOf(header);
        rows = rows.stream().map(List::copyOf).toList();
    }



    public static CsvTable parse(String csvContent) {
        if (csvContent == null || csvContent.isBlank()) {
            throw new IllegalArgumentException("The CSV file is empty.");
        }

        try (Reader reader = new StringReader(csvContent);
             CSVParser parser = CSVFormat.RFC4180.parse(reader)) {
            List<CSVRecord> records = parser.getRecords();
            if (records.isEmpty()) {
                throw new IllegalArgumentException("The CSV file has no header.");
            }

            List<String> header = new ArrayList<>();
            Set<String> seenHeaders = new HashSet<>();
            for (String raw : records.get(0)) {
                String name = raw == null ? "" : raw.trim();
                if (header.isEmpty() && !name.isEmpty() && name.charAt(0) == '\uFEFF') {
                    name = name.substring(1).trim();
                }
                if (name.isBlank()) {
                    throw new IllegalArgumentException("The CSV contains an empty column name.");
                }
                String normalized = name.toLowerCase(Locale.ROOT);
                if (!seenHeaders.add(normalized)) {
                    throw new IllegalArgumentException("The CSV contains a duplicate column name: " + name);
                }
                header.add(name);
            }

            if (header.isEmpty()) {
                throw new IllegalArgumentException("The CSV has no columns.");
            }

            List<List<String>> rows = new ArrayList<>();
            for (int i = 1; i < records.size(); i++) {
                CSVRecord record = records.get(i);
                if (record.size() > header.size()) {
                    throw new IllegalArgumentException(
                            "CSV data row " + i + " has " + record.size()
                                    + " fields, but the header has " + header.size() + ".");
                }

                // Missing trailing fields are treated as empty cells, preserving completeness checks.
                List<String> row = new ArrayList<>(header.size());
                for (int c = 0; c < header.size(); c++) {
                    String value = c < record.size() ? record.get(c) : "";
                    row.add(value == null ? "" : value.trim());
                }
                if (row.stream().allMatch(String::isBlank)) {
                    continue;
                }
                rows.add(row);
            }
            return new CsvTable(header, rows);
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not read the CSV file.", e);
        }
    }

    public List<String> column(int index) {
        if (index < 0 || index >= header.size()) {
            throw new IndexOutOfBoundsException("Invalid CSV column index: " + index);
        }
        List<String> values = new ArrayList<>(rows.size());
        for (List<String> row : rows) {
            values.add(row.get(index));
        }
        return values;
    }

    public static Double toNumber(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        if (text.isEmpty() || !NUMBER_PATTERN.matcher(text).matches()) {
            return null;
        }
        try {
            return Double.parseDouble(text.replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public List<Map<String, Object>> summary() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (int c = 0; c < header.size(); c++) {
            List<String> values = column(c);
            long emptyCount = values.stream().filter(String::isBlank).count();
            long numericCount = values.stream().filter(v -> toNumber(v) != null).count();
            Map<String, Long> counts = new LinkedHashMap<>();
            for (String value : values) {
                if (!value.isBlank()) {
                    counts.merge(value, 1L, Long::sum);
                }
            }
            List<Map<String, Object>> topValues = counts.entrySet().stream()
                    .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                    .limit(8)
                    .map(e -> Map.<String, Object>of("value", e.getKey(), "count", e.getValue()))
                    .toList();

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("column", header.get(c));
            item.put("rowCount", rows.size());
            item.put("emptyCount", emptyCount);
            item.put("distinctCount", counts.size());
            item.put("numericCount", numericCount);
            item.put("topValues", topValues);
            result.add(item);
        }
        return result;
    }
}
