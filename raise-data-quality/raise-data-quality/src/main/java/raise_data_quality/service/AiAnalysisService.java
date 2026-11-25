
package raise_data_quality.service;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import raise_data_quality.service.csv.CsvBatchReader;
import raise_data_quality.service.validation.DataQualityChecker;
import raise_data_quality.service.validation.DataQualityChecker.ValueLocation;
import raise_data_quality.service.analyst.PythonAgentClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.*;
import java.util.UUID;

@Service
public class AiAnalysisService {

    private static final List<String> CATEGORIES =
            List.of(
                    "completeness",
                    "validity",
                    "uniqueness",
                    "consistency",
                    "plausibility"
            );

    private static final double MIN_MATCH_CONFIDENCE = 0.5;

    private final AiService aiService;
    private final CsvProfilerService csvProfilerService;
    private final DataQualityChecker checker;
    private final PythonAgentClient pythonAgentClient;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public AiAnalysisService(
            AiService aiService,
            CsvProfilerService csvProfilerService,
            DataQualityChecker checker,
            PythonAgentClient pythonAgentClient
    ) {
        this.aiService = aiService;
        this.csvProfilerService = csvProfilerService;
        this.checker = checker;
        this.pythonAgentClient = pythonAgentClient;
    }

    public record ColumnSummary(
            String column,
            long totalRows,
            long emptyCount,
            double missingPercentage,
            long distinctCount,
            String inferredType,
            Double min,
            Double max,
            Double mean,
            Map<String, Long> topValues,
            String schemaField,
            JsonNode schemaRule
    ) {}

    public record IssueItem(
            String column,
            String issue,
            String severity,
            String checkType,
            int occurrences,
            List<Integer> batches,
            String explanation,
            List<String> evidence,
            String recommendation
    ) {}

    private record RawFinding(
            String dimension,
            String column,
            String issue,
            String severity,
            String checkType,
            int occurrences,
            Set<Integer> batches,
            String explanation,
            List<String> evidence,
            String recommendation
    ) {}

    private static class AggregatedIssue {

        final String dimension;
        final String column;
        final String issue;
        final String severity;
        final String checkType;
        final String explanation;
        final String recommendation;

        int occurrences = 0;

        final Set<Integer> batches = new TreeSet<>();
        final Set<String> evidence = new LinkedHashSet<>();

        AggregatedIssue(
                String dimension,
                String column,
                String issue,
                String severity,
                String checkType,
                String explanation,
                String recommendation
        ) {
            this.dimension = dimension;
            this.column = column;
            this.issue = issue;
            this.severity = severity;
            this.checkType = checkType;
            this.explanation = explanation;
            this.recommendation = recommendation;
        }
    }

    public Map<String, Object> analyze(
            MultipartFile datasetFile,
            MultipartFile metadataFile,
            MultipartFile madmpFile
    ) throws Exception {

        if (datasetFile == null || datasetFile.isEmpty()) {
            throw new IllegalArgumentException(
                    "Dataset CSV file is required."
            );
        }

        // 1. Fast streaming profiling
        CsvProfilerService.DatasetProfile datasetProfile;

        try (CsvBatchReader reader =
                     new CsvBatchReader(datasetFile.getInputStream())) {

            datasetProfile = csvProfilerService.profileStreaming(
                    datasetFile.getOriginalFilename(),
                    reader,
                    DataQualityChecker.BATCH_SIZE
            );
        }

        List<String> headers = datasetProfile.columns().stream()
                .map(CsvProfilerService.ColumnProfile::name)
                .toList();

        if (headers.isEmpty()) {
            throw new IllegalArgumentException(
                    "CSV file has no columns."
            );
        }

        // 2. Parse metadata and maDMP
        JsonNode uploadedMetadata =
                metadataFile != null && !metadataFile.isEmpty()
                        ? objectMapper.readTree(metadataFile.getBytes())
                        : null;

        JsonNode matchingDataset = null;
        JsonNode payloadSchema = null;

        if (madmpFile != null && !madmpFile.isEmpty()) {

            JsonNode madmpRoot =
                    objectMapper.readTree(madmpFile.getBytes());

            JsonNode datasets =
                    madmpRoot.path("dmp").path("dataset");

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

        // 3. Column matching via LLM
        Map<String, String> fieldByColumn = new LinkedHashMap<>();

        if (payloadSchema != null) {

            List<ColumnSummary> initialProfile =
                    toCompactAiProfile(datasetProfile, Map.of(), null);

            String matchingResponse = aiService.describeColumns(
                    objectMapper.writeValueAsString(initialProfile),
                    payloadSchema.toString()
            );

            JsonNode rawMatches =
                    objectMapper.readTree(extractJson(matchingResponse));

            extractAiColumnMatches(
                    rawMatches,
                    headers,
                    payloadSchema,
                    fieldByColumn
            );
        }

        // 4. Backend rule validation and batch indexing
        JsonNode schemaForJava =
                payloadSchema != null
                        ? payloadSchema
                        : emptyObjectSchema();

        DataQualityChecker.ValidationResult validationResult =
                checker.validate(
                        datasetFile::getInputStream,
                        schemaForJava,
                        fieldByColumn
                );

        List<RawFinding> allRawFindings = new ArrayList<>();

        for (DataQualityChecker.Finding f : validationResult.findings()) {

            allRawFindings.add(new RawFinding(
                    f.dimension(),
                    f.column(),
                    f.issue(),
                    f.severity(),
                    "deterministic",
                    1,
                    f.batch() > 0
                            ? Set.of(f.batch())
                            : Set.of(),
                    f.explanation(),
                    f.value() != null
                            ? List.of(f.value())
                            : List.of(),
                    f.recommendation()
            ));
        }

        // 5. LLM semantic and metadata-driven assessment
        Map<String, Object> metadataContext = new LinkedHashMap<>();

        if (uploadedMetadata != null) {
            metadataContext.put("uploadedMetadata", uploadedMetadata);
        }

        if (matchingDataset != null) {
            metadataContext.put(
                    "madmpDataset",
                    extractDatasetMetadata(matchingDataset)
            );
        }

        String metadataJson =
                objectMapper.writeValueAsString(metadataContext);

        String schemaJson =
                payloadSchema != null
                        ? payloadSchema.toString()
                        : "{}";

        List<ColumnSummary> enrichedProfile =
                toCompactAiProfile(
                        datasetProfile,
                        fieldByColumn,
                        payloadSchema
                );

        try {

            String aiRaw = aiService.assessDataQuality(
                    objectMapper.writeValueAsString(enrichedProfile),
                    metadataJson,
                    schemaJson
            );

            JsonNode aiFindings =
                    objectMapper.readTree(extractJson(aiRaw))
                            .path("findings");

            if (aiFindings.isArray()) {

                for (JsonNode node : aiFindings) {

                    String dimension =
                            node.path("dimension").asText("plausibility");

                    if (!CATEGORIES.contains(dimension)) {
                        dimension = "plausibility";
                    }

                    String column = node.path("column").isString()
                            ? node.path("column").asText()
                            : null;

                    if (column != null && !headers.contains(column)) {
                        column = null;
                    }

                    String issue = node.path("issue")
                            .asText("Potential data quality issue");

                    String severity = node.path("severity")
                            .asText("medium");

                    String explanation = node.path("explanation")
                            .asText("");

                    String recommendation = node.path("recommendation")
                            .asText("");

                    List<String> evidence = new ArrayList<>();

                    for (JsonNode ev : node.path("evidence")) {
                        String value = ev.asText("").trim();

                        if (!value.isEmpty()) {
                            evidence.add(value);
                        }
                    }

                    String lowerExp =
                            explanation.toLowerCase(Locale.ROOT);

                    if (lowerExp.contains("no missingness")
                            || lowerExp.contains("no defect")
                            || lowerExp.contains("no consistency defect")
                            || lowerExp.contains("with no duplicates")
                            || lowerExp.contains("confirms uniqueness")) {
                        continue;
                    }

                    int occurrences = 0;
                    Set<Integer> batches = new TreeSet<>();

                    if (column != null && !evidence.isEmpty()) {

                        @SuppressWarnings("unchecked")
                        Map<String, ValueLocation> colLocs =
                                (Map<String, ValueLocation>)
                                        validationResult.valueLocations()
                                                .get(column);

                        if (colLocs != null) {

                            for (String ev : evidence) {

                                ValueLocation loc = colLocs.get(ev);

                                if (loc == null && ev.contains(":")) {
                                    loc = colLocs.get(
                                            ev.substring(
                                                    0,
                                                    ev.lastIndexOf(':')
                                            ).trim()
                                    );
                                }

                                if (loc != null) {
                                    occurrences += (int) loc.count;
                                    batches.addAll(loc.batches);
                                }
                            }
                        }
                    }

                    if (occurrences == 0) {
                        occurrences = Math.max(1, evidence.size());
                    }

                    if (batches.isEmpty()) {
                        batches.add(1);
                    }

                    allRawFindings.add(new RawFinding(
                            dimension,
                            column,
                            issue,
                            severity,
                            "ai",
                            occurrences,
                            batches,
                            explanation,
                            evidence,
                            recommendation
                    ));
                }
            }

        } catch (RuntimeException e) {

            System.err.println(
                    "AI assessment failed: " + e.getMessage()
            );

            throw e;
        }

        // 6. Build final Java analysis response
        Map<String, Object> response =
                new LinkedHashMap<>(
                        buildCleanResponse(allRawFindings)
                );

        response.put("totalRows", datasetProfile.rowCount());

        // 7. Upload the original CSV to Python AI Agent (best-effort so analysis still works if agent is offline)
        String agentSessionId = UUID.randomUUID().toString();
        try {
            PythonAgentClient.AgentDatasetResponse agentUpload =
                    pythonAgentClient.uploadDataset(
                            agentSessionId,
                            datasetFile
                    );

            response.put("agentSessionId", agentUpload.session_id());
            response.put("agentFilename", agentUpload.filename());
            response.put("agentReady", true);
            response.put("agentRowCount", agentUpload.row_count());
            response.put("agentColumnCount", agentUpload.column_count());
        } catch (RuntimeException error) {
            response.put("agentReady", false);
            response.put("agentError", error.getMessage());
        }

        return response;
    }

    private void extractAiColumnMatches(
            JsonNode raw,
            List<String> headers,
            JsonNode payloadSchema,
            Map<String, String> fieldByColumn
    ) {
        Set<String> usedFields = new HashSet<>();

        for (JsonNode m : raw.path("columns")) {

            String col = m.path("column").asText("").trim();

            String field = m.path("schemaField").isString()
                    ? m.path("schemaField").asText("").trim()
                    : "";

            double confidence =
                    m.path("confidence").asDouble(0.0);

            if (headers.contains(col)
                    && !fieldByColumn.containsKey(col)
                    && !field.isEmpty()
                    && payloadSchema.path("properties").has(field)
                    && confidence >= MIN_MATCH_CONFIDENCE
                    && usedFields.add(field)) {

                fieldByColumn.put(col, field);
            }
        }
    }

    private Map<String, Object> buildCleanResponse(
            List<RawFinding> rawFindings
    ) {
        Map<String, AggregatedIssue> grouped = new LinkedHashMap<>();
        int totalOccurrences = 0;

        for (RawFinding f : rawFindings) {

            totalOccurrences += f.occurrences();

            String key = f.dimension()
                    + "|" + f.column()
                    + "|" + f.issue()
                    + "|" + f.severity()
                    + "|" + f.checkType()
                    + (f.column() == null
                    ? "|" + f.explanation()
                    : "");

            AggregatedIssue agg = grouped.computeIfAbsent(
                    key,
                    k -> new AggregatedIssue(
                            f.dimension(),
                            f.column(),
                            f.issue(),
                            f.severity(),
                            f.checkType(),
                            f.explanation(),
                            f.recommendation()
                    )
            );

            agg.occurrences += f.occurrences();
            agg.batches.addAll(f.batches());

            for (String ev : f.evidence()) {
                if (agg.evidence.size() < 8) {
                    agg.evidence.add(ev);
                }
            }
        }

        Map<String, Object> findingsByDimension =
                new LinkedHashMap<>();

        for (String category : CATEGORIES) {
            findingsByDimension.put(
                    category,
                    new ArrayList<IssueItem>()
            );
        }

        for (AggregatedIssue agg : grouped.values()) {

            @SuppressWarnings("unchecked")
            List<IssueItem> list =
                    (List<IssueItem>) findingsByDimension.get(
                            agg.dimension
                    );

            list.add(new IssueItem(
                    agg.column,
                    agg.issue,
                    agg.severity,
                    agg.checkType,
                    agg.occurrences,
                    List.copyOf(agg.batches),
                    agg.explanation,
                    List.copyOf(agg.evidence),
                    agg.recommendation
            ));
        }

        Map<String, Object> response = new LinkedHashMap<>();

        response.put("totalIssues", grouped.size());
        response.put("totalOccurrences", totalOccurrences);
        response.put("findings", findingsByDimension);

        return response;
    }

    private List<ColumnSummary> toCompactAiProfile(
            CsvProfilerService.DatasetProfile datasetProfile,
            Map<String, String> fieldByColumn,
            JsonNode payloadSchema
    ) {
        List<ColumnSummary> result = new ArrayList<>();

        for (CsvProfilerService.ColumnProfile col :
                datasetProfile.columns()) {

            List<Map.Entry<String, Long>> sorted =
                    col.valueCounts().entrySet().stream()
                            .sorted((a, b) ->
                                    Long.compare(b.getValue(), a.getValue()))
                            .toList();

            Map<String, Long> topCounts = new LinkedHashMap<>();

            sorted.stream()
                    .limit(10)
                    .forEach(e -> topCounts.put(
                            e.getKey(),
                            e.getValue()
                    ));

            if (sorted.size() > 10) {
                sorted.stream()
                        .skip(Math.max(10, sorted.size() - 5))
                        .forEach(e -> topCounts.put(
                                e.getKey(),
                                e.getValue()
                        ));
            }

            String field = fieldByColumn.get(col.name());

            JsonNode rule =
                    field != null && payloadSchema != null
                            ? payloadSchema.path("properties").path(field)
                            : null;

            Double mean = col.meanValue() != null
                    ? Math.round(col.meanValue() * 1000.0) / 1000.0
                    : null;

            result.add(new ColumnSummary(
                    col.name(),
                    datasetProfile.rowCount(),
                    col.emptyCount(),
                    Math.round(col.missingPercentage() * 100.0) / 100.0,
                    col.distinctCount(),
                    col.inferredType(),
                    col.minValue(),
                    col.maxValue(),
                    mean,
                    topCounts,
                    field,
                    rule
            ));
        }

        return result;
    }

    private ObjectNode emptyObjectSchema() {
        ObjectNode empty = objectMapper.createObjectNode();

        empty.put("type", "object");
        empty.putObject("properties");

        return empty;
    }

    private String extractJson(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');

        if (start == -1 || end < start) {
            throw new IllegalStateException(
                    "The AI response did not contain valid JSON."
            );
        }

        return raw.substring(start, end + 1);
    }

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

                if (normalizedHeader.length() >= 3
                        && normalizedDataset.contains(normalizedHeader)) {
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
        if (schema == null
                || !schema.isObject()
                || !"object".equals(schema.path("type").asText())) {
            return false;
        }

        JsonNode properties = schema.path("properties");

        return properties.isObject() && !properties.isEmpty();
    }

    private Map<String, Object> extractDatasetMetadata(
            JsonNode dataset
    ) {
        Map<String, Object> metadata = new LinkedHashMap<>();

        metadata.put("title", dataset.path("title"));
        metadata.put("description", dataset.path("description"));
        metadata.put("keyword", dataset.path("keyword"));
        metadata.put("distribution", dataset.path("distribution"));
        metadata.put(
                "data_quality_assurance",
                dataset.path("data_quality_assurance")
        );

        return metadata;
    }
}
