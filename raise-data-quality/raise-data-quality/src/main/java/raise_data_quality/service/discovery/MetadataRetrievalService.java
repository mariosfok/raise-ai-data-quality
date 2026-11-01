
package raise_data_quality.service.discovery;

import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Service
public class MetadataRetrievalService {

    private final RestClient restClient;

    public MetadataRetrievalService() {
        this.restClient = RestClient.builder().build();
    }

    public RetrievedMetadata retrieve(JsonNode record) {

        JsonNode metadata = record.path("metadata");

        String id = record.path("id").asString("");
        String doi = record.path("doi").asString("");
        String title = metadata.path("title").asString("");
        String description = metadata.path("description").asString("");

        String recordUrl = record.path("links")
                .path("html")
                .asString("https://zenodo.org/records/" + id);

        String madmpContent = retrieveMadmpFile(
                record.path("files")
        );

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

        if (!files.isArray() || files.isEmpty()) {
            return null;
        }

        List<JsonNode> jsonFiles = new ArrayList<>();

        for (JsonNode file : files) {

            String filename = file.path("key").asString("");
            String mimetype = file.path("type").asString("");

            boolean isJson =
                    filename.toLowerCase().endsWith(".json") ||
                            mimetype.toLowerCase().contains("json");

            if (isJson) {
                jsonFiles.add(file);
            }
        }

        // Prefer files whose names contain "dmp".
        jsonFiles.sort(
                Comparator.comparing(
                        file -> !file.path("key")
                                .asString("")
                                .toLowerCase()
                                .contains("dmp")
                )
        );

        for (JsonNode file : jsonFiles) {

            String filename = file.path("key").asString("");

            String downloadUrl = file.path("links")
                    .path("self")
                    .asString("");

            if (downloadUrl.isBlank()) {
                continue;
            }

            try {

                String content = restClient.get()
                        .uri(downloadUrl)
                        .retrieve()
                        .body(String.class);

                if (content != null && !content.isBlank()) {
                    return content;
                }

            } catch (RestClientException exception) {

                System.err.println(
                        "Failed to download Zenodo file: " +
                                filename +
                                " | URL: " + downloadUrl +
                                " | Error: " + exception.getMessage()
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
