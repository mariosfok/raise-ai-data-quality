
package raise_data_quality.service.discovery;

import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

@Service
public class MetadataRetrievalService {

    private final RestClient restClient;

    public MetadataRetrievalService() {
        this.restClient = RestClient.builder().build();
    }

    public RetrievedMetadata retrieve(JsonNode record) {

        JsonNode metadata = record.path("metadata");

        System.out.println("=== ZENODO FILES ===");
        System.out.println(record.path("files").toPrettyString());
        System.out.println("====================");

        String id = record.path("id").asString("");
        String doi = record.path("doi").asString("");
        String title = metadata.path("title").asString("");
        String description = metadata.path("description").asString("");

        String recordUrl = record.path("links")
                .path("html")
                .asString("https://zenodo.org/records/" + id);

        String madmpContent = retrieveMadmpFile(record.path("files"));

        return new RetrievedMetadata(
                id,
                doi,
                title,
                description,
                recordUrl,
                madmpContent
        );
    }

    private String retrieveMadmpFile(JsonNode files) {

        if (!files.isArray()) {
            return null;
        }

        for (JsonNode file : files) {

            String filename = file.path("key").asString("");

            if (!filename.toLowerCase().contains("dmp")) {
                continue;
            }

            // Το Zenodo επιστρέφει το URL στο links.self
            String downloadUrl = file.path("links")
                    .path("self")
                    .asString("");

            if (downloadUrl.isBlank()) {
                continue;
            }

            try {
                return restClient.get()
                        .uri(downloadUrl)
                        .retrieve()
                        .body(String.class);

            } catch (RestClientException exception) {
                throw new IllegalStateException(
                        "Could not retrieve maDMP file: " + filename,
                        exception
                );
            }
        }

        return null;
    }

    public record RetrievedMetadata(
            String recordId,
            String doi,
            String title,
            String description,
            String recordUrl,
            String madmpContent
    ) {
    }
}
