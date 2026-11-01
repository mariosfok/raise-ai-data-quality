
package raise_data_quality.service.discovery;

import org.springframework.stereotype.Service;
import raise_data_quality.dto.MetadataDiscoveryResult;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
public class MetadataDiscoveryService {

    private final RepositorySearchService repositorySearchService;
    private final MetadataRetrievalService metadataRetrievalService;
    private final MetadataParserService metadataParserService;

    public MetadataDiscoveryService(
            RepositorySearchService repositorySearchService,
            MetadataRetrievalService metadataRetrievalService,
            MetadataParserService metadataParserService
    ) {
        this.repositorySearchService = repositorySearchService;
        this.metadataRetrievalService = metadataRetrievalService;
        this.metadataParserService = metadataParserService;
    }

    public MetadataDiscoveryResult discover(
            String doi,
            JsonNode uploadedMadmp
    ) {

        List<String> warnings = new ArrayList<>();

        String repository = null;
        String recordId = null;
        String foundDoi = null;
        String title = null;
        String description = null;
        String recordUrl = null;

        JsonNode madmpDocument = uploadedMadmp;

        if (doi != null && !doi.isBlank()) {

            Optional<JsonNode> record =
                    repositorySearchService.searchZenodoByDoi(doi);

            if (record.isPresent()) {

                repository = "Zenodo";

                var retrieved =
                        metadataRetrievalService.retrieve(record.get());

                recordId = retrieved.recordId();
                foundDoi = retrieved.doi();
                title = retrieved.title();
                description = retrieved.description();
                recordUrl = retrieved.recordUrl();

                if (madmpDocument == null) {
                    madmpDocument = metadataParserService.parse(
                            retrieved.madmpContent()
                    );
                }

            } else {
                warnings.add(
                        "No matching record was found in Zenodo."
                );
            }
        }

        JsonNode payloadSchema =
                metadataParserService.findPayloadSchema(madmpDocument);

        boolean metadataFound = title != null || description != null;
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
                warnings
        );
    }
}