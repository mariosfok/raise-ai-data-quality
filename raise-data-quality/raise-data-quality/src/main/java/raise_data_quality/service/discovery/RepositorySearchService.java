
package raise_data_quality.service.discovery;

import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

import java.util.Optional;

@Service
public class RepositorySearchService {

    private final RestClient restClient;

    public RepositorySearchService() {
        this.restClient = RestClient.builder()
                .baseUrl("https://zenodo.org")
                .build();
    }

    public Optional<JsonNode> searchZenodoByDoi(String doi) {

        String normalizedDoi = normalizeDoi(doi);

        String prefix = "10.5281/zenodo.";

        if (normalizedDoi.startsWith(prefix)) {

            String recordId = normalizedDoi.substring(prefix.length());

            try {
                JsonNode record = restClient.get()
                        .uri("/api/records/{id}", recordId)
                        .retrieve()
                        .body(JsonNode.class);

                if (record != null &&
                        normalizedDoi.equalsIgnoreCase(
                                record.path("doi").asString("")
                        )) {
                    return Optional.of(record);
                }

            } catch (RestClientException ignored) {
            }
        }

        JsonNode results = searchZenodo(
                "doi:\"" + normalizedDoi + "\""
        );

        if (!results.isArray() || results.isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(results.get(0));
    }

    public JsonNode searchZenodo(String query) {

        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException(
                    "Search query cannot be empty."
            );
        }

        try {
            JsonNode response = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/api/records")
                            .queryParam("q", query)
                            .queryParam("sort", "bestmatch")
                            .queryParam("size", 10)
                            .build())
                    .retrieve()
                    .body(JsonNode.class);

            if (response == null) {
                throw new IllegalStateException(
                        "Zenodo returned an empty response."
                );
            }

            return response.path("hits").path("hits");

        } catch (RestClientException exception) {
            throw new IllegalStateException(
                    "Could not search Zenodo for: " + query,
                    exception
            );
        }
    }

    /**
     * Searches for DMP records potentially related to a dataset PID.
     */
    public JsonNode searchZenodoForMadmp(String datasetPid) {

        if (datasetPid != null && !datasetPid.isBlank()) {

            JsonNode results = searchZenodo(
                    "\"" + datasetPid.trim() + "\""
            );

            if (results.isArray() && !results.isEmpty()) {
                return results;
            }
        }

        return searchZenodo(
                "\"data management plan\" OR maDMP"
        );
    }

    private String normalizeDoi(String doi) {

        return doi.trim()
                .replace("https://doi.org/", "")
                .replace("http://doi.org/", "")
                .replace("https://dx.doi.org/", "");
    }
}
