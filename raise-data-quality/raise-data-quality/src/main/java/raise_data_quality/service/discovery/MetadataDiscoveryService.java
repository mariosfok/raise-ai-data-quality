package raise_data_quality.service.discovery;

import org.springframework.stereotype.Service;
import raise_data_quality.dto.MetadataDiscoveryResult;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
public class MetadataDiscoveryService {

    private static final double MIN_MATCH_CONFIDENCE = 0.75;

    private final RepositorySearchService repositorySearchService;
    private final MetadataRetrievalService metadataRetrievalService;
    private final MetadataParserService metadataParserService;
    private final MetadataMatchingService metadataMatchingService;

    public MetadataDiscoveryService(
            RepositorySearchService repositorySearchService,
            MetadataRetrievalService metadataRetrievalService,
            MetadataParserService metadataParserService,
            MetadataMatchingService metadataMatchingService
    ) {
        this.repositorySearchService = repositorySearchService;
        this.metadataRetrievalService = metadataRetrievalService;
        this.metadataParserService = metadataParserService;
        this.metadataMatchingService = metadataMatchingService;
    }

    // Keeps the existing method available for requests without a CSV profile.
    public MetadataDiscoveryResult discover(
            String doi,
            String query,
            JsonNode uploadedMadmp
    ) throws IOException {
        return discover(doi, query, uploadedMadmp, null);
    }

    public MetadataDiscoveryResult discover(
            String doi,
            String query,
            JsonNode uploadedMadmp,
            String profileJson
    ) throws IOException {

        List<String> warnings = new ArrayList<>();
        List<JsonNode> records = new ArrayList<>();

        String repository = null;
        String recordId = null;
        String foundDoi = null;
        String title = null;
        String description = null;
        String recordUrl = null;

        JsonNode madmpDocument = uploadedMadmp;
        String schemaSource = null;

        if (uploadedMadmp != null
                && metadataParserService.findPayloadSchema(uploadedMadmp) != null) {
            schemaSource = "UPLOADED_MADMP";
        }

        // 1. Search by DOI if one was provided.
        if (doi != null && !doi.isBlank()) {

            Optional<JsonNode> record =
                    repositorySearchService.searchZenodoByDoi(doi);

            record.ifPresent(records::add);

            if (records.isEmpty()) {
                warnings.add("No matching record was found in Zenodo.");
            }

            // 2. Otherwise, search by title or keyword.
        } else if (query != null && !query.isBlank()) {

            JsonNode searchResults =
                    repositorySearchService.searchZenodo(query);

            if (searchResults.isArray()) {
                for (JsonNode record : searchResults) {
                    records.add(record);
                }
            }

            if (records.isEmpty()) {
                warnings.add(
                        "No matching records were found in Zenodo for: " + query
                );
            }

            // 3. If we have a CSV profile, ask AI to select a relevant record.
            if (!records.isEmpty()
                    && profileJson != null
                    && !profileJson.isBlank()) {

                System.out.println("=== CSV PROFILE ===");
                System.out.println(profileJson);
                System.out.println("===================");
                JsonNode matchResult =
                        metadataMatchingService.match(profileJson, searchResults);
                System.out.println("=== AI METADATA MATCHING ===");
                System.out.println(matchResult.toPrettyString());
                System.out.println("============================");

                boolean isRelevant =
                        matchResult.path("isRelevant").asBoolean(false);

                double confidence =
                        matchResult.path("confidence").asDouble(0.0);

                String selectedRecordId =
                        matchResult.path("selectedRecordId").asString("");

                if (!isRelevant
                        || selectedRecordId.isBlank()
                        || confidence < MIN_MATCH_CONFIDENCE) {

                    records.clear();

                    String reason =
                            matchResult.path("reason").asString("");

                    warnings.add(
                            "AI could not identify a sufficiently relevant "
                                    + "Zenodo record. "
                                    + (reason.isBlank() ? "" : reason)
                    );

                } else {

                    // Keep only the record selected by AI.
                    JsonNode selectedRecord = null;

                    for (JsonNode record : records) {
                        String candidateId =
                                record.path("id").asString("");

                        if (candidateId.equals(selectedRecordId)) {
                            selectedRecord = record;
                            break;
                        }
                    }

                    records.clear();

                    if (selectedRecord != null) {
                        records.add(selectedRecord);
                    } else {
                        warnings.add(
                                "AI selected a record that was not present "
                                        + "in the Zenodo search results."
                        );
                    }
                }
            }
        }

        // 4. Retrieve only the selected record (or the exact DOI record).
        for (JsonNode record : records) {

            repository = "Zenodo";

            var retrieved =
                    metadataRetrievalService.retrieve(record);

            recordId = retrieved.recordId();
            foundDoi = retrieved.doi();
            title = retrieved.title();
            description = retrieved.description();
            recordUrl = retrieved.recordUrl();

            // Do not replace a maDMP explicitly uploaded by the user.
            if (uploadedMadmp == null
                    && retrieved.madmpContent() != null
                    && !retrieved.madmpContent().isBlank()) {

                JsonNode candidateMadmp =
                        metadataParserService.parse(retrieved.madmpContent());

                JsonNode candidateSchema =
                        metadataParserService.findPayloadSchema(candidateMadmp);

                if (candidateSchema != null) {
                    madmpDocument = candidateMadmp;
                    schemaSource = "ZENODO_MADMP";
                } else {
                    warnings.add(
                            "A maDMP file was retrieved, but it contains "
                                    + "no valid payload_schema."
                    );
                }
            }
        }

        // 5. Extract the final payload_schema.
        JsonNode payloadSchema =
                metadataParserService.findPayloadSchema(madmpDocument);

        boolean metadataFound =
                (title != null && !title.isBlank())
                        || (description != null && !description.isBlank());

        boolean madmpFound = payloadSchema != null;

        if (madmpDocument == null) {
            warnings.add("No maDMP document was provided or discovered.");
        } else if (!madmpFound) {
            warnings.add(
                    "A maDMP document was found, but it contains no valid payload_schema."
            );
        }

        return new MetadataDiscoveryResult(
                metadataFound,
                madmpFound,
                repository,
                recordId,
                foundDoi,
                title,
                description,
                recordUrl,
                payloadSchema,
                warnings,
                null,
                null,
                schemaSource
        );
    }
}