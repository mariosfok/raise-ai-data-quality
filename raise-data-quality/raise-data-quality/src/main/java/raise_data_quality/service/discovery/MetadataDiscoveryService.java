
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
            String identifier,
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

        if (madmpDocument == null &&
                identifier != null &&
                !identifier.isBlank()) {

            if (isZenodoDoi(identifier)) {

                Optional<JsonNode> record =
                        repositorySearchService.searchZenodoByDoi(identifier);

                if (record.isPresent()) {

                    var retrieved =
                            metadataRetrievalService.retrieve(record.get());

                    repository = "Zenodo";
                    recordId = retrieved.recordId();
                    foundDoi = retrieved.doi();
                    title = retrieved.title();
                    description = retrieved.description();
                    recordUrl = retrieved.recordUrl();

                    madmpDocument = metadataParserService.parse(
                            retrieved.madmpContent()
                    );

                } else {
                    warnings.add(
                            "No matching Zenodo record was found for the DOI."
                    );
                }

            } else {

                JsonNode candidates =
                        repositorySearchService.searchZenodoForMadmp(identifier);

                if (candidates.isArray()) {

                    for (JsonNode candidate : candidates) {

                        try {
                            var retrieved =
                                    metadataRetrievalService.retrieve(candidate);

                            JsonNode document =
                                    metadataParserService.parse(
                                            retrieved.madmpContent()
                                    );

                            if (document == null) {
                                continue;
                            }

                            JsonNode candidateSchema =
                                    metadataParserService.findPayloadSchema(document);

                            if (candidateSchema == null) {
                                continue;
                            }

                            repository = "Zenodo";
                            recordId = retrieved.recordId();
                            foundDoi = retrieved.doi();
                            title = retrieved.title();
                            description = retrieved.description();
                            recordUrl = retrieved.recordUrl();

                            madmpDocument = document;

                            break;

                        } catch (Exception exception) {
                            warnings.add(
                                    "A candidate record could not be retrieved."
                            );
                        }
                    }
                }

                if (madmpDocument == null) {
                    warnings.add(
                            "No matching maDMP with payload_schema was found."
                    );
                }
            }
        }

        JsonNode payloadSchema =
                metadataParserService.findPayloadSchema(madmpDocument);

        boolean metadataFound =
                title != null || description != null;

        boolean madmpFound =
                madmpDocument != null;

        if (madmpDocument == null) {

            warnings.add(
                    "No maDMP document was provided or discovered."
            );

        } else if (!madmpFound || payloadSchema == null) {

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

    private boolean isZenodoDoi(String identifier) {

        return identifier != null &&
                identifier.trim()
                        .replace("https://doi.org/", "")
                        .startsWith("10.5281/zenodo.");
    }
}
