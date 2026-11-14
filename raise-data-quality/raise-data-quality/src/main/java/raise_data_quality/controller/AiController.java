
package raise_data_quality.controller;

import raise_data_quality.service.CsvProfilerService;
import raise_data_quality.service.csv.CsvBatchReader;
import raise_data_quality.service.csv.CsvInputSupplier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.service.AiService;
import raise_data_quality.service.validation.DataQualityChecker;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/ai")
public class AiController {

    private static final List<String> CATEGORIES =
            List.of("completeness", "validity", "uniqueness", "consistency", "plausibility");

    private static final Pattern NUMBER =
            Pattern.compile("[-+]?\\d+([.,]\\d+)?([eE][-+]?\\d+)?");

    private static final double MIN_CONFIDENCE = 0.5;
    private static final int MAX_ROWS_PER_VALUE = 5;

    private final AiService aiService;
    private final CsvProfilerService csvProfilerService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final DataQualityChecker checker;

    public AiController(
            AiService aiService,
            CsvProfilerService csvProfilerService,
            DataQualityChecker checker
    ) {
        this.aiService = aiService;
        this.csvProfilerService = csvProfilerService;
        this.checker = checker;
    }

    @PostMapping(value = "/analyze", consumes = "multipart/form-data")
    public Map<String, Object> analyze(
            @RequestParam("dataset") MultipartFile datasetFile,
            @RequestParam(value = "metadata", required = false) MultipartFile metadataFile,
            @RequestParam(value = "madmp", required = false) MultipartFile madmpFile
    ) throws Exception {

        if (datasetFile == null || datasetFile.isEmpty()) {
            throw new IllegalArgumentException("Dataset CSV file is required.");
        }

        CsvProfilerService.DatasetProfile datasetProfile;

        try (CsvBatchReader reader =
                     new CsvBatchReader(datasetFile.getInputStream())) {

            datasetProfile = csvProfilerService.profileStreaming(
                    datasetFile.getOriginalFilename(),
                    reader,
                    1000
            );
        }

        List<String> headers = datasetProfile.columns().stream()
                .map(CsvProfilerService.ColumnProfile::name)
                .toList();

        if (headers.isEmpty()) {
            throw new IllegalArgumentException("CSV file has no columns.");
        }

        List<Map<String, Object>> profile = toAiProfile(datasetProfile);
        String profileJson = objectMapper.writeValueAsString(profile);

        // Metadata is independent from the maDMP.
        JsonNode uploadedMetadata = null;

        if (metadataFile != null && !metadataFile.isEmpty()) {
            uploadedMetadata = objectMapper.readTree(metadataFile.getBytes());
        }

        JsonNode madmpRoot = null;
        JsonNode matchingDataset = null;
        JsonNode payloadSchema = null;

        if (madmpFile != null && !madmpFile.isEmpty()) {

            madmpRoot = objectMapper.readTree(madmpFile.getBytes());
            JsonNode datasets = madmpRoot.path("dmp").path("dataset");

            if (datasets.isArray() && !datasets.isEmpty()) {
                matchingDataset = findMatchingDataset(datasets, headers);
            }

            if (matchingDataset != null) {
                payloadSchema = findPayloadSchema(matchingDataset);

                if (!isValidPayloadSchema(payloadSchema)) {
                    payloadSchema = null;
                }
            }
        }

        // Build one metadata context for the AI.
        Map<String, Object> metadataContext = new LinkedHashMap<>();

        if (uploadedMetadata != null) {
            metadataContext.put("datasetMetadata", uploadedMetadata);
        }

        if (matchingDataset != null) {
            metadataContext.put(
                    "madmpDatasetMetadata",
                    extractDatasetMetadata(matchingDataset)
            );
        }

        String metadataJson = objectMapper.writeValueAsString(metadataContext);

        boolean hasSchema = payloadSchema != null;

        JsonNode columnMatches;

        if (hasSchema) {

            String matchingResponse = aiService.describeColumns(
                    profileJson,
                    payloadSchema.toString()
            );

            JsonNode rawMatches =
                    objectMapper.readTree(extractJson(matchingResponse));

            columnMatches = cleanMatches(rawMatches, headers, payloadSchema);

        } else {
            columnMatches = unmatchedColumns(headers);
        }

        Map<String, String> fieldByColumn = new LinkedHashMap<>();
        int matchedCount = 0;

        for (JsonNode match : columnMatches.path("columns")) {

            if (match.path("matched").asBoolean(false)) {

                fieldByColumn.put(
                        match.path("column").asText(),
                        match.path("schemaField").asText()
                );

                matchedCount++;
            }
        }

        // Use an empty schema when no maDMP schema exists.
        JsonNode schemaForJava;

        if (hasSchema) {
            schemaForJava = payloadSchema;
        } else {

            ObjectNode emptySchema = objectMapper.createObjectNode();
            emptySchema.put("type", "object");
            emptySchema.putObject("properties");

            schemaForJava = emptySchema;
        }

        List<DataQualityChecker.Finding> javaFindings = checker.check(
                datasetFile::getInputStream,
                schemaForJava,
                columnMatches
        );

        List<Map<String, Object>> allIssues = new ArrayList<>();

        for (DataQualityChecker.Finding finding : javaFindings) {

            Map<String, Object> item = new LinkedHashMap<>();

            item.put("dimension", finding.dimension());
            item.put("location", location(finding.row(), finding.column()));
            item.put("row", finding.row());
            item.put("column", finding.column());
            item.put("value", finding.value());
            item.put("issue", finding.issue());
            item.put("explanation", finding.explanation());
            item.put("severity", finding.severity());
            item.put("source", "java");

            allIssues.add(item);
        }

        boolean aiChecked = false;

        try {

            allIssues.addAll(aiIssues(
                    datasetFile::getInputStream,
                    headers,
                    profile,
                    metadataJson,
                    fieldByColumn,
                    schemaForJava,
                    javaFindings
            ));

            aiChecked = true;

        } catch (RuntimeException e) {
            // Keep deterministic findings if the AI service is unavailable.
        }

        List<Map<String, Object>> aggregatedIssues = aggregateIssues(allIssues);

        Map<String, Object> analysis = new LinkedHashMap<>();

        analysis.put(
                "summary",
                summary(matchedCount, headers.size(), aggregatedIssues.size(), hasSchema)
        );

        analysis.put("matchedColumns", columnMatches.path("columns"));
        analysis.put("totalIssues", aggregatedIssues.size());
        analysis.put("totalOccurrences", allIssues.size());
        analysis.put("aiChecked", aiChecked);
        analysis.put("metadataProvided", uploadedMetadata != null);
        analysis.put("findings", groupByCategory(aggregatedIssues));

        Map<String, Object> response = new LinkedHashMap<>();

        response.put("datasetFilename", datasetFile.getOriginalFilename());
        response.put("schemaSource", hasSchema ? "MADMP" : "NONE");
        response.put("columnMatches", columnMatches);
        response.put("analysis", analysis);

        return response;
    }

    // ---------- AI profile ----------

    private List<Map<String, Object>> toAiProfile(
            CsvProfilerService.DatasetProfile datasetProfile
    ) {

        List<Map<String, Object>> result = new ArrayList<>();

        for (CsvProfilerService.ColumnProfile column : datasetProfile.columns()) {

            Map<String, Object> item = new LinkedHashMap<>();

            long numbers = column.typeCounts().getOrDefault("integer", 0L)
                    + column.typeCounts().getOrDefault("decimal", 0L);

            item.put("column", column.name());

            // Total dataset rows, including malformed records.
            item.put("rows", datasetProfile.rowCount());

            // Rows used for this column's profiling.
            item.put("validRows", column.totalRows());

            item.put("malformedRows", datasetProfile.malformedRowCount());
            item.put("malformedRowSamples", datasetProfile.malformedRowSamples());

            item.put("empty", column.emptyCount());
            item.put("distinct", column.distinctCount());
            item.put("numbers", numbers);
            item.put("examples", column.sampleValues());

            item.put("inferredType", column.inferredType());
            item.put("typeCounts", column.typeCounts());
            item.put("min", column.minValue());
            item.put("max", column.maxValue());
            item.put("mean", column.meanValue());
            item.put("valueCounts", column.valueCounts());
            item.put("distinctCountExact", column.distinctCountExact());
            item.put("valueCountsTruncated", column.valueCountsTruncated());
            item.put("missingPercentage", column.missingPercentage());

            result.add(item);
        }

        return result;
    }

    private JsonNode unmatchedColumns(List<String> headers) {

        ObjectNode result = objectMapper.createObjectNode();
        ArrayNode columns = result.putArray("columns");

        for (String header : headers) {

            ObjectNode match = columns.addObject();

            match.put("column", header);
            match.put("role", "text");
            match.putNull("schemaField");
            match.put("confidence", 0.0);
            match.put("matched", false);
        }

        return result;
    }

    // ---------- Helpers ----------

    private Double toNumber(String s) {

        if (!NUMBER.matcher(s).matches()) {
            return null;
        }

        return Double.parseDouble(s.replace(',', '.'));
    }

    // ---------- Column matching ----------

    private JsonNode cleanMatches(
            JsonNode raw,
            List<String> header,
            JsonNode payloadSchema
    ) {

        Set<String> usedFields = new HashSet<>();
        ArrayNode columns = objectMapper.createArrayNode();

        for (String name : header) {

            JsonNode suggestion = null;

            for (JsonNode m : raw.path("columns")) {

                if (m.path("column").asText("").trim().equals(name)) {
                    suggestion = m;
                    break;
                }
            }

            String role = "text";
            String field = "";
            double confidence = 0;

            if (suggestion != null) {

                role = suggestion.path("role").asText("text");

                if (suggestion.path("schemaField").isString()) {
                    field = suggestion.path("schemaField").asText("");
                }

                confidence = suggestion.path("confidence").asDouble(0);
            }

            JsonNode property = payloadSchema.path("properties").path(field);

            boolean identifierToMeasurement =
                    "identifier".equals(role) && isMeasurementField(field, property);

            boolean semanticallyCompatible =
                    hasSemanticOverlap(name, field, property)
                            || hasSemanticSynonym(name, field, property);

            boolean ok = !field.isBlank()
                    && payloadSchema.path("properties").has(field)
                    && confidence >= MIN_CONFIDENCE
                    && !identifierToMeasurement
                    && semanticallyCompatible
                    && usedFields.add(field);

            ObjectNode node = objectMapper.createObjectNode();

            node.put("column", name);
            node.put("role", role);

            if (ok) {
                node.put("schemaField", field);
            } else {
                node.putNull("schemaField");
            }

            node.put("confidence", Math.round(confidence * 100) / 100.0);
            node.put("matched", ok);

            columns.add(node);
        }

        ObjectNode result = objectMapper.createObjectNode();
        result.set("columns", columns);

        return result;
    }

    private boolean isMeasurementField(String field, JsonNode property) {

        String normalized = (field + " "
                + property.path("title").asText("") + " "
                + property.path("description").asText(""))
                .toLowerCase(Locale.ROOT);

        return List.of(
                "length", "width", "height", "weight",
                "temperature", "distance", "duration",
                "pressure", "speed", "age", "score"
        ).stream().anyMatch(normalized::contains);
    }

    private boolean hasSemanticOverlap(
            String csvColumn,
            String schemaField,
            JsonNode property
    ) {

        Set<String> csvWords = semanticWords(csvColumn);
        Set<String> schemaWords = semanticWords(schemaField);

        schemaWords.addAll(semanticWords(property.path("title").asText("")));
        schemaWords.addAll(semanticWords(property.path("description").asText("")));

        csvWords.retainAll(schemaWords);

        return !csvWords.isEmpty();
    }

    private boolean hasSemanticSynonym(
            String csvColumn,
            String schemaField,
            JsonNode property
    ) {

        Set<String> csvWords = semanticWords(csvColumn);
        Set<String> schemaWords = semanticWords(schemaField);

        schemaWords.addAll(semanticWords(property.path("title").asText("")));
        schemaWords.addAll(semanticWords(property.path("description").asText("")));

        Map<String, Set<String>> synonyms = Map.of(
                "species", Set.of("variety", "kind", "type"),
                "variety", Set.of("species", "kind", "type"),
                "dob", Set.of("birth", "date"),
                "zipcode", Set.of("postal", "code")
        );

        for (String word : csvWords) {

            Set<String> related = synonyms.getOrDefault(word, Set.of());

            for (String schemaWord : schemaWords) {

                if (related.contains(schemaWord)) {
                    return true;
                }
            }
        }

        return false;
    }

    private Set<String> semanticWords(String value) {

        if (value == null || value.isBlank()) {
            return new HashSet<>();
        }

        String normalized = value.replaceAll("([a-z])([A-Z])", "$1 $2")
                .toLowerCase(Locale.ROOT);

        Set<String> words = new HashSet<>();

        for (String word : normalized.replaceAll("[^a-z0-9]+", " ")
                .trim().split("\\s+")) {

            if (!word.isBlank()
                    && !Set.of("cm", "mm", "km", "kg", "g", "m").contains(word)) {
                words.add(word);
            }
        }

        return words;
    }

    // ---------- AI quality check ----------

    private List<Map<String, Object>> aiIssues(
            CsvInputSupplier csvSupplier,
            List<String> headers,
            List<Map<String, Object>> profile,
            String metadataJson,
            Map<String, String> fieldByColumn,
            JsonNode payloadSchema,
            List<DataQualityChecker.Finding> alreadyFound
    ) throws IOException {

        List<Map<String, Object>> forAi = new ArrayList<>();

        for (Map<String, Object> column : profile) {

            String field = fieldByColumn.get((String) column.get("column"));

            Map<String, Object> entry = new LinkedHashMap<>(column);

            if (field != null) {
                entry.put("schemaField", field);
                entry.put("schemaRule", payloadSchema.path("properties").path(field));
            }

            forAi.add(entry);
        }

        String answer = aiService.assessDataQuality(
                objectMapper.writeValueAsString(forAi),
                metadataJson,
                payloadSchema.toString()
        );

        JsonNode found = objectMapper.readTree(extractJson(answer)).path("findings");

        Map<String, Map<String, List<Integer>>> rowLookup =
                rowsOfAll(csvSupplier, headers, found);

        Set<String> taken = new HashSet<>();

        for (DataQualityChecker.Finding finding : alreadyFound) {
            taken.add(finding.row() + "|" + finding.column());
        }

        List<Map<String, Object>> out = new ArrayList<>();

        if (!found.isArray()) {
            return out;
        }

        for (JsonNode f : found) {

            String column = f.path("column").asText("");

            if (!headers.contains(column)) {
                continue;
            }

            String value = f.path("value").isString()
                    ? f.path("value").asText()
                    : null;

            if (value != null && value.isBlank()) {
                value = null;
            }

            String dimension = f.path("dimension").asText("plausibility");

            if (!CATEGORIES.contains(dimension)) {
                dimension = "plausibility";
            }

            List<Integer> rows = value == null
                    ? List.of()
                    : rowLookup.getOrDefault(column, Map.of())
                    .getOrDefault(value, List.of());

            if (value != null && rows.isEmpty()) {
                continue;
            }

            if (rows.isEmpty() || rows.size() > MAX_ROWS_PER_VALUE) {
                rows = List.of(0);
            }

            for (int row : rows) {

                if (row > 0 && !taken.add(row + "|" + column)) {
                    continue;
                }

                out.add(issue(
                        dimension,
                        row,
                        column,
                        value,
                        f.path("issue").asText(""),
                        f.path("explanation").asText(""),
                        f.path("severity").asText("medium"),
                        "ai"
                ));
            }
        }

        return out;
    }

    private Map<String, Map<String, List<Integer>>> rowsOfAll(
            CsvInputSupplier csvSupplier,
            List<String> headers,
            JsonNode findings
    ) throws IOException {

        if (!findings.isArray() || findings.isEmpty()) {
            return Map.of();
        }

        Map<String, Map<String, Set<String>>> requested = new LinkedHashMap<>();

        for (JsonNode finding : findings) {

            String column = finding.path("column").asText("");

            if (column.isBlank() || !headers.contains(column)) {
                continue;
            }

            String value = finding.path("value").isString()
                    ? finding.path("value").asText()
                    : null;

            if (value == null || value.isBlank()) {
                continue;
            }

            requested
                    .computeIfAbsent(column, key -> new LinkedHashMap<>())
                    .computeIfAbsent(normalizeValue(value), key -> new LinkedHashSet<>())
                    .add(value);
        }

        if (requested.isEmpty()) {
            return Map.of();
        }

        Map<String, Integer> indexes = new LinkedHashMap<>();

        for (String column : requested.keySet()) {
            indexes.put(column, headers.indexOf(column));
        }

        Map<String, Map<String, List<Integer>>> result = new LinkedHashMap<>();

        for (Map.Entry<String, Map<String, Set<String>>> columnEntry
                : requested.entrySet()) {

            Map<String, List<Integer>> values = new LinkedHashMap<>();

            for (Set<String> originalValues : columnEntry.getValue().values()) {

                for (String originalValue : originalValues) {
                    values.put(originalValue, new ArrayList<>());
                }
            }

            result.put(columnEntry.getKey(), values);
        }

        try (CsvBatchReader reader = new CsvBatchReader(csvSupplier.open())) {

            List<CsvBatchReader.CsvRow> batch;

            while (!(batch = reader.readBatch(1000)).isEmpty()) {

                for (CsvBatchReader.CsvRow row : batch) {

                    // Ignore malformed records.
                    if (!row.consistent()) {
                        continue;
                    }

                    List<String> rowValues = row.values();

                    for (Map.Entry<String, Integer> columnEntry : indexes.entrySet()) {

                        int columnIndex = columnEntry.getValue();

                        if (columnIndex < 0 || columnIndex >= rowValues.size()) {
                            continue;
                        }

                        String actualValue = rowValues.get(columnIndex);

                        if (actualValue == null) {
                            continue;
                        }

                        String normalizedValue = normalizeValue(actualValue);

                        Set<String> matchingValues = requested
                                .get(columnEntry.getKey())
                                .get(normalizedValue);

                        if (matchingValues == null) {
                            continue;
                        }

                        Map<String, List<Integer>> columnResults =
                                result.get(columnEntry.getKey());

                        for (String requestedValue : matchingValues) {

                            List<Integer> matchingRows =
                                    columnResults.get(requestedValue);

                            if (matchingRows.size() < MAX_ROWS_PER_VALUE + 1) {
                                matchingRows.add(Math.toIntExact(row.rowNumber()));
                            }
                        }
                    }
                }
            }
        }

        return result;
    }

    private String normalizeValue(String value) {

        String trimmed = value.trim();

        Double number = toNumber(trimmed);

        if (number != null && Double.isFinite(number)) {
            return "NUMBER:" + number;
        }

        return "TEXT:" + trimmed;
    }

    // Kept for possible future single-value lookups.
    private List<Integer> rowsOf(
            CsvInputSupplier csvSupplier,
            List<String> headers,
            String column,
            String value
    ) throws IOException {

        int columnIndex = headers.indexOf(column);

        if (columnIndex < 0) {
            return List.of();
        }

        List<Integer> rows = new ArrayList<>();
        Double wanted = toNumber(value);

        try (CsvBatchReader reader =
                     new CsvBatchReader(csvSupplier.open())) {

            List<CsvBatchReader.CsvRow> batch;

            scan:
            while (!(batch = reader.readBatch(1000)).isEmpty()) {

                for (CsvBatchReader.CsvRow record : batch) {

                    // Ignore malformed records.
                    if (!record.consistent()) {
                        continue;
                    }

                    if (columnIndex >= record.values().size()) {
                        continue;
                    }

                    String cell = record.values()
                            .get(columnIndex)
                            .trim();

                    boolean same = cell.equals(value)
                            || (wanted != null && wanted.equals(toNumber(cell)));

                    if (same) {

                        rows.add(Math.toIntExact(record.rowNumber()));

                        if (rows.size() > MAX_ROWS_PER_VALUE) {
                            break scan;
                        }
                    }
                }
            }
        }

        return rows;
    }

    // ---------- Building the answer ----------

    private Map<String, Object> issue(
            String dimension,
            int row,
            String column,
            String value,
            String issue,
            String explanation,
            String severity,
            String source
    ) {

        Map<String, Object> item = new LinkedHashMap<>();

        item.put("dimension", dimension);
        item.put("location", location(row, column));
        item.put("row", row);
        item.put("column", column);
        item.put("value", value);
        item.put("issue", issue);
        item.put("explanation", explanation);
        item.put("severity", severity);
        item.put("source", source);

        return item;
    }

    private String location(int row, String column) {

        if (column == null) {
            return "whole dataset";
        }

        if (row <= 0) {
            return "column " + column + " (all rows)";
        }

        return "row " + row + ", column " + column;
    }

    private List<Map<String, Object>> aggregateIssues(
            List<Map<String, Object>> issues
    ) {

        Map<String, Map<String, Object>> grouped = new LinkedHashMap<>();

        for (Map<String, Object> issue : issues) {

            String key = String.join("|",
                    String.valueOf(issue.get("dimension")),
                    String.valueOf(issue.get("column")),
                    String.valueOf(issue.get("issue")),
                    String.valueOf(issue.get("severity")));

            Map<String, Object> aggregate = grouped.get(key);

            if (aggregate == null) {

                aggregate = new LinkedHashMap<>();

                aggregate.put("dimension", issue.get("dimension"));
                aggregate.put("column", issue.get("column"));

                aggregate.put("location", issue.get("column") == null
                        ? "whole dataset"
                        : "column " + issue.get("column"));

                aggregate.put("issue", issue.get("issue"));
                aggregate.put("explanation", issue.get("explanation"));
                aggregate.put("severity", issue.get("severity"));
                aggregate.put("occurrences", 0);
                aggregate.put("sampleValues", new LinkedHashSet<String>());
                aggregate.put("sources", new LinkedHashSet<String>());

                grouped.put(key, aggregate);
            }

            aggregate.put(
                    "occurrences",
                    (Integer) aggregate.get("occurrences") + 1
            );

            Object value = issue.get("value");

            @SuppressWarnings("unchecked")
            Set<String> sampleValues =
                    (Set<String>) aggregate.get("sampleValues");

            if (value != null && sampleValues.size() < 5) {
                sampleValues.add(String.valueOf(value));
            }

            @SuppressWarnings("unchecked")
            Set<String> sources =
                    (Set<String>) aggregate.get("sources");

            sources.add(String.valueOf(issue.get("source")));
        }

        List<Map<String, Object>> result = new ArrayList<>();

        for (Map<String, Object> aggregate : grouped.values()) {

            @SuppressWarnings("unchecked")
            Set<String> sampleValues =
                    (Set<String>) aggregate.remove("sampleValues");

            aggregate.put("sampleValues", List.copyOf(sampleValues));

            @SuppressWarnings("unchecked")
            Set<String> sources =
                    (Set<String>) aggregate.remove("sources");

            aggregate.put("sources", List.copyOf(sources));

            result.add(aggregate);
        }

        return result;
    }

    private Map<String, List<Map<String, Object>>> groupByCategory(
            List<Map<String, Object>> issues
    ) {

        Map<String, List<Map<String, Object>>> grouped = new LinkedHashMap<>();

        for (String category : CATEGORIES) {
            grouped.put(category, new ArrayList<>());
        }

        for (Map<String, Object> item : issues) {

            String category = (String) item.get("dimension");

            Map<String, Object> copy = new LinkedHashMap<>(item);
            copy.remove("dimension");

            grouped.computeIfAbsent(category, k -> new ArrayList<>()).add(copy);
        }

        Comparator<Map<String, Object>> byColumn =
                Comparator.comparing(m -> String.valueOf(m.get("column")));

        grouped.values().forEach(list -> list.sort(byColumn));

        return grouped;
    }

    private String summary(
            int matched,
            int columns,
            int issues,
            boolean hasSchema
    ) {

        String matching = hasSchema
                ? matched + " of " + columns + " columns matched to the maDMP. "
                : "No maDMP schema was supplied; general data quality analysis was performed. ";

        if (issues == 0) {
            return matching + "No data quality issues found.";
        }

        return matching + issues + " data quality issue(s) found.";
    }

    private String extractJson(String raw) {

        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');

        if (start == -1 || end == -1 || end < start) {
            throw new IllegalStateException(
                    "The AI response did not contain valid JSON."
            );
        }

        return raw.substring(start, end + 1);
    }

    // ---------- maDMP helpers ----------

    private JsonNode findMatchingDataset(
            JsonNode datasets,
            List<String> csvHeaders
    ) {

        if (datasets == null || !datasets.isArray() || datasets.isEmpty()) {
            return null;
        }

        if (datasets.size() == 1) {
            return datasets.get(0);
        }

        JsonNode bestDataset = null;
        int bestScore = 0;

        for (JsonNode dataset : datasets) {

            String normalizedDataset = dataset.toString()
                    .toLowerCase()
                    .replaceAll("[^a-z0-9]", "");

            int score = 0;

            for (String header : csvHeaders) {

                String normalizedHeader = header
                        .toLowerCase()
                        .replaceAll("[^a-z0-9]", "");

                if (normalizedHeader.length() < 3) {
                    continue;
                }

                if (normalizedDataset.contains(normalizedHeader)) {
                    score++;
                }
            }

            if (score > bestScore) {
                bestScore = score;
                bestDataset = dataset;
            }
        }

        return bestDataset;
    }

    private JsonNode findPayloadSchema(JsonNode node) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }

        if (node.isObject()) {

            JsonNode schema = node.get("payload_schema");

            if (isValidPayloadSchema(schema)) {
                return schema;
            }

            for (var field : node.properties()) {

                JsonNode result = findPayloadSchema(field.getValue());

                if (result != null) {
                    return result;
                }
            }
        }

        if (node.isArray()) {

            for (JsonNode item : node) {

                JsonNode result = findPayloadSchema(item);

                if (result != null) {
                    return result;
                }
            }
        }

        return null;
    }

    private boolean isValidPayloadSchema(JsonNode schema) {

        if (schema == null || !schema.isObject()) {
            return false;
        }

        if (!"object".equals(schema.path("type").asText())) {
            return false;
        }

        JsonNode properties = schema.path("properties");

        if (!properties.isObject() || properties.isEmpty()) {
            return false;
        }

        for (var field : properties.properties()) {

            JsonNode fieldSchema = field.getValue();

            if (!fieldSchema.isObject()) {
                return false;
            }

            String type = fieldSchema.path("type").asText();

            if (!List.of(
                    "string",
                    "number",
                    "integer",
                    "boolean",
                    "array",
                    "object"
            ).contains(type)) {
                return false;
            }
        }

        return true;
    }

    private Map<String, Object> extractDatasetMetadata(JsonNode dataset) {

        Map<String, Object> metadata = new LinkedHashMap<>();

        metadata.put("title", dataset.path("title"));
        metadata.put("description", dataset.path("description"));
        metadata.put("distribution", dataset.path("distribution"));

        return metadata;
    }

    // ---------- Exception handlers ----------

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(
            IllegalArgumentException e
    ) {

        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler({IllegalStateException.class, RestClientException.class})
    public ResponseEntity<Map<String, String>> aiError(Exception e) {

        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of(
                        "error",
                        "The AI server failed or is not reachable: " + e.getMessage()
                ));
    }
}
