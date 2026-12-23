package raise_data_quality.service.schema;

import org.springframework.stereotype.Service;
import raise_data_quality.dto.SchemaSuggestion;
import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.CsvProfilerService;
import raise_data_quality.service.analyst.PythonAgentClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Dataset without maDMP: the Python AI Agent suggests the payload schema,
 * Java checks it against the data and wraps it in a draft maDMP
 * that the user has to confirm.
 */
@Service
public class SchemaGenerationService {

    private final PythonAgentClient pythonAgentClient;
    private final CsvProfilerService profilerService;
    private final SchemaValidationService validationService;
    private final ObjectMapper objectMapper;

    public SchemaGenerationService(
            PythonAgentClient pythonAgentClient,
            CsvProfilerService profilerService,
            SchemaValidationService validationService,
            ObjectMapper objectMapper
    ) {
        this.pythonAgentClient = pythonAgentClient;
        this.profilerService = profilerService;
        this.validationService = validationService;
        this.objectMapper = objectMapper;
    }

    public SchemaSuggestion suggest(
            String filename,
            CsvTable table,
            String title,
            String description,
            String doi,
            List<String> warnings
    ) {

        // 1. Java describes the data
        CsvProfilerService.DatasetProfile profile = profilerService.profile(filename, table);

        // 2. Python AI Agent (single LLM gateway) suggests the schema rules
        JsonNode suggestion = pythonAgentClient.suggestSchema(
                objectMapper.writeValueAsString(profile),
                objectMapper.writeValueAsString(table.summary()),
                title,
                description
        );
        JsonNode fields = suggestion.path("fields");

        // 3. Java keeps only the rules the data supports
        SchemaValidationService.Checked checked = validationService.check(fields, table);

        // 4. a draft maDMP around the schema, to be confirmed by the user
        JsonNode madmp = draftMadmp(checked.schema(), filename, title, description, doi);

        return new SchemaSuggestion(
                "ai_suggested",
                true,
                madmp,
                checked.schema(),
                checked.rationales(),
                checked.adjustments(),
                warnings
        );
    }

    /**
     * Deterministic fallback when the LLM cannot return a schema (e.g. provider outage,
     * rate limit, or very wide CSV). Builds an editable baseline schema directly from
     * the Java column profile so the user never receives an empty maDMP template.
     */
    public SchemaSuggestion suggestFromProfileFallback(
            String filename,
            CsvTable table,
            String title,
            String description,
            String doi,
            List<String> warnings
    ) {
        CsvProfilerService.DatasetProfile profile = profilerService.profile(filename, table);

        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        ArrayNode required = schema.putArray("required");

        List<SchemaValidationService.FieldRationale> rationales = new ArrayList<>();

        for (CsvProfilerService.ColumnProfile col : profile.columns()) {
            ObjectNode rule = properties.putObject(col.name());
            String inferred = col.inferredType() == null ? "string" : col.inferredType();

            // Map profiler types into valid JSON Schema types
            switch (inferred) {
                case "integer" -> rule.put("type", "integer");
                case "number" -> rule.put("type", "number");
                case "date" -> {
                    rule.put("type", "string");
                    rule.put("format", "date");
                }
                default -> rule.put("type", "string");
            }

            // Mark non-empty columns as required in the baseline draft (user can toggle later)
            if (col.totalRows() > 0 && col.emptyCount() == 0) {
                required.add(col.name());
            }

            rationales.add(new SchemaValidationService.FieldRationale(
                    col.name(),
                    "Inferred deterministically from CSV column profile (AI suggestion unavailable)."
            ));
        }

        JsonNode madmp = draftMadmp(schema, filename, title, description, doi);

        return new SchemaSuggestion(
                "profile_fallback",
                true,
                madmp,
                schema,
                rationales,
                List.of(),
                warnings
        );
    }

    // A minimal draft following the RDA DMP Common Standard field names.
    // It is NOT a complete maDMP: contact, costs, distribution etc. are left to the user.
    private JsonNode draftMadmp(ObjectNode schema, String filename, String title,
                                String description, String doi) {

        String today = LocalDate.now().toString();
        String datasetTitle = title == null || title.isBlank() ? filename : title;

        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode dmp = root.putObject("dmp");
        dmp.put("title", "Draft maDMP for " + datasetTitle);
        dmp.put("description", "Generated from an AI suggestion. Not yet confirmed by the user.");
        dmp.put("created", today);
        dmp.put("modified", today);
        dmp.put("language", "eng");
        dmp.put("ethical_issues_exist", "unknown");

        ObjectNode dmpId = dmp.putObject("dmp_id");
        dmpId.put("identifier", "draft-" + UUID.randomUUID());
        dmpId.put("type", "other");

        ObjectNode dataset = dmp.putArray("dataset").addObject();
        dataset.put("title", datasetTitle);
        if (description != null && !description.isBlank()) {
            dataset.put("description", description);
        }
        ObjectNode datasetId = dataset.putObject("dataset_id");
        boolean hasDoi = doi != null && !doi.isBlank();
        datasetId.put("identifier", hasDoi ? doi.trim() : filename);
        datasetId.put("type", hasDoi ? "doi" : "other");
        dataset.put("personal_data", "unknown");
        dataset.put("sensitive_data", "unknown");
        dataset.set("payload_schema", schema);

        return root;
    }

    private String extractJson(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start == -1 || end < start) {
            throw new IllegalStateException("The AI response did not contain valid JSON.");
        }
        return raw.substring(start, end + 1);
    }
}