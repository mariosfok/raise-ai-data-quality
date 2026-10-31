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

        // 1. Try direct lookup using the Zenodo record ID.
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

            } catch (RestClientException exception) {
                // Direct lookup failed. Try the search API below.
            }
        }

        // 2. Fallback: search by the documented DOI field.
        try {
            JsonNode response = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/api/records")
                            .queryParam("q", "doi:\"" + normalizedDoi + "\"")
                            .queryParam("size", 1)
                            .build())
                    .retrieve()
                    .body(JsonNode.class);

            if (response == null) {
                return Optional.empty();
            }

            JsonNode hits = response.path("hits").path("hits");

            if (!hits.isArray() || hits.isEmpty()) {
                return Optional.empty();
            }

            return Optional.of(hits.get(0));

        } catch (RestClientException exception) {
            throw new IllegalStateException(
                    "Could not search Zenodo for DOI: " + normalizedDoi,
                    exception
            );
        }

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
                            .queryParam("size", 5)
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


    private String normalizeDoi(String doi) {

        return doi.trim()
                .replace("https://doi.org/", "")
                .replace("http://doi.org/", "")
                .replace("https://dx.doi.org/", "");
    }
}