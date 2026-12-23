package raise_data_quality.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests verifying public-deployment security guards when enabled via properties:
 * optional X-API-Key authentication filter and disabled external database endpoints.
 */
@SpringBootTest(properties = {
        "app.security.api-key=test-secret-key",
        "database.endpoints.enabled=false"
})
@AutoConfigureMockMvc
class SecurityGuardsEnabledTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void healthEndpoint_remainsPublicWithoutApiKey() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void apiEndpointWithoutApiKey_returns401Unauthorized() throws Exception {
        mockMvc.perform(get("/api/ai/agent/sessions"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.retryable").value(false));
    }

    @Test
    void apiEndpointWithWrongApiKey_returns401Unauthorized() throws Exception {
        mockMvc.perform(get("/api/ai/agent/sessions")
                        .header("X-API-Key", "wrong-key"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void apiEndpointWithValidApiKey_succeeds() throws Exception {
        mockMvc.perform(get("/api/ai/agent/sessions")
                        .header("X-API-Key", "test-secret-key"))
                .andExpect(status().isOk());
    }

    @Test
    void disabledDatabaseEndpoint_returns403EvenWithValidApiKey() throws Exception {
        String body = """
                {
                  "dbType": "postgresql",
                  "host": "localhost",
                  "port": 5432,
                  "databaseName": "test",
                  "username": "tester",
                  "password": "secret"
                }
                """;

        mockMvc.perform(post("/api/database/connect")
                        .header("X-API-Key", "test-secret-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DATABASE_ENDPOINTS_DISABLED"));
    }
}
