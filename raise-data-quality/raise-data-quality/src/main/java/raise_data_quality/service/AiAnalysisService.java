
package raise_data_quality.service;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.service.csv.CsvBatchReader;
import raise_data_quality.service.validation.DataQualityChecker;
import raise_data_quality.service.validation.DataQualityChecker.ValueLocation;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.*;

@Service
public class AiAnalysisService {

    private static final List<String> CATEGORIES =
            List.of("completeness", "validity", "uniqueness",
                    "consistency", "plausibility");

    private static final Set<String> AI_ALLOWED_CATEGORIES =
            Set.of("consistency", "plausibility");

    private static final double MIN_MATCH_CONFIDENCE = 0.5;

    private final AiService aiService;
    private final CsvProfilerService csvProfilerService;
    private final DataQualityChecker checker;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AiAnalysisService(
            AiService aiService,
            CsvProfilerService csvProfilerService,
            DataQualityChecker checker
    ) {
        this.aiService = aiService;
        this.csvProfilerService = csvProfilerService;
        this.checker = checker;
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
            List<String> detectionMethods,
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
            List<String> detectionMethods,
            int occurrences,
            Set<Integer> batches,
            String explanation,
            List<String> evidence,
            String recommendation
    ) {}


    private static class AggregatedIssue {
        final Set<String> detectionMethods = new LinkedHashSet<>();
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

        // 1. Streaming profiling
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

        // 4. Deterministic validation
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
                    f.detectionMethods(),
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

        // 5. Prepare AI context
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

        // 6. AI semantic assessment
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

                    // Reject findings explicitly marked as not issues.
                    if (node.has("isIssue")
                            && !node.path("isIssue").asBoolean(false)) {
                        continue;
                    }

                    String dimension =
                            node.path("dimension").asText("plausibility")
                                    .toLowerCase(Locale.ROOT);

                    // AI is only responsible for semantic categories.
                    if (!AI_ALLOWED_CATEGORIES.contains(dimension)) {
                        continue;
                    }

                    String column = node.path("column").isString()
                            ? node.path("column").asText().trim()
                            : null;

                    // AI findings must reference an existing CSV column.
                    if (column == null
                            || column.isEmpty()
                            || !headers.contains(column)) {
                        continue;
                    }

                    String issue = node.path("issue")
                            .asText("Potential data quality issue");

                    String severity = normalizeSeverity(
                            node.path("severity").asText("medium")
                    );

                    String explanation = node.path("explanation")
                            .asText("");

                    String recommendation = node.path("recommendation")
                            .asText("");

                    // Reject explanations that contradict the finding.
                    if (isExplicitlyNegative(explanation)) {
                        continue;
                    }

                    // Extract evidence.
                    List<String> evidence = new ArrayList<>();

                    for (JsonNode ev : node.path("evidence")) {

                        String value = ev.asText("").trim();

                        if (!value.isEmpty()
                                && !evidence.contains(value)) {
                            evidence.add(value);
                        }
                    }

                    // AI findings must provide evidence.
                    if (evidence.isEmpty()) {
                        continue;
                    }

                    // 7. Verify evidence against actual CSV values.
                    @SuppressWarnings("unchecked")
                    Map<String, ValueLocation> colLocs =
                            (Map<String, ValueLocation>)
                                    validationResult.valueLocations()
                                            .get(column);

                    if (colLocs == null) {
                        continue;
                    }

                    int occurrences = 0;
                    Set<Integer> batches = new TreeSet<>();
                    List<String> verifiedEvidence = new ArrayList<>();

                    Set<String> uniqueEvidence =
                            new LinkedHashSet<>(evidence);

                    for (String ev : uniqueEvidence) {

                        ValueLocation loc = colLocs.get(ev);

                        // Support evidence formatted as "value: context".
                        if (loc == null && ev.contains(":")) {

                            String candidate = ev.substring(
                                    0,
                                    ev.lastIndexOf(':')
                            ).trim();

                            loc = colLocs.get(candidate);

                            if (loc != null) {
                                ev = candidate;
                            }
                        }

                        // Ignore evidence that does not exist in the CSV.
                        if (loc == null) {
                            continue;
                        }

                        verifiedEvidence.add(ev);

                        occurrences += (int) loc.count;
                        batches.addAll(loc.batches);
                    }

                    // Do not accept a finding without verified evidence.
                    if (verifiedEvidence.isEmpty() || occurrences == 0) {
                        continue;
                    }

                    if (batches.isEmpty()) {
                        continue;
                    }


                    allRawFindings.add(new RawFinding(
                            dimension,
                            column,
                            issue,
                            severity,
                            "ai",
                            List.of("AI semantic assessment"),
                            occurrences,
                            batches,
                            explanation,
                            verifiedEvidence,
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

        // 8. Build final response
        Map<String, Object> response =
                new LinkedHashMap<>(
                        buildCleanResponse(allRawFindings)
                );

        response.put("totalRows", datasetProfile.rowCount());

        return response;
    }

    /**
     * Rejects AI findings whose explanation explicitly states
     * that no data quality problem exists.
     */
    private boolean isExplicitlyNegative(String explanation) {

        if (explanation == null || explanation.isBlank()) {
            return true;
        }

        String text = explanation
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");

        List<String> negativePhrases = List.of(

                "no issue",
                "no issues",
                "no defect",
                "no defects",
                "no problem",
                "no problems",

                "no inconsistency",
                "no inconsistencies",
                "no consistency defect",

                "no variant spellings",
                "no spelling differences",
                "spelling is consistent",

                "no duplicates",
                "with no duplicates",
                "confirms uniqueness",

                "no missingness",
                "no missing values",

                "no implausible values",
                "no implausible value",
                "no outliers",

                "within the expected range",
                "within the expected biological range",
                "within the normal range",

                "consistent with the metadata",
                "consistent with metadata",

                "no data quality issue",
                "no data quality issues"
        );

        for (String phrase : negativePhrases) {
            if (text.contains(phrase)) {
                return true;
            }
        }

        return false;
    }

    private String normalizeSeverity(String severity) {

        if (severity == null) {
            return "medium";
        }

        return switch (severity.toLowerCase(Locale.ROOT)) {
            case "low" -> "low";
            case "high" -> "high";
            default -> "medium";
        };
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

            String key = f.dimension()
                    + "|" + f.column()
                    + "|" + f.issue()
                    + "|" + f.severity()
                    + "|" + f.checkType()
                    + (f.column() == null ? "|" + f.explanation() : "");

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
            agg.detectionMethods.addAll(f.detectionMethods());

            for (String evidence : f.evidence()) {
                if (agg.evidence.size() < 8) {
                    agg.evidence.add(evidence);
                }
            }

            totalOccurrences += f.occurrences();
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
                    List.copyOf(agg.detectionMethods),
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

        if (datasets.size() == 1) {
            return datasets.get(0);
        }

        JsonNode bestDataset = null;
        int bestScore = 0;

        for (JsonNode dataset : datasets) {

            String normalizedDataset = dataset.toString()
                    .toLowerCase(Locale.ROOT)
                    .replaceAll("[^a-z0-9]", "");

            int score = 0;

            for (String header : csvHeaders) {

                String normalizedHeader = header
                        .toLowerCase(Locale.ROOT)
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
