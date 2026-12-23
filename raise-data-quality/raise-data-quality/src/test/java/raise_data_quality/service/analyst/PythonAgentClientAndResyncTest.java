package raise_data_quality.service.analyst;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.client.RestClient;
import raise_data_quality.service.AiAgentService;
import raise_data_quality.service.CsvProfilerService;
import raise_data_quality.service.analyst.model.SessionStatus;
import raise_data_quality.service.analyst.persistence.InMemorySessionRepository;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real HTTP integration tests for Spring Boot <-> Python AI Agent communication:
 * covers failure modes (unavailable, timeout, 502 LLM error, 504 timeout, invalid JSON),
 * session expiration (410), and automatic session re-sync on Python 404.
 */
class PythonAgentClientAndResyncTest {

    private HttpServer mockPythonServer;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @AfterEach
    void tearDown() {
        if (mockPythonServer != null) {
            mockPythonServer.stop(0);
        }
    }

    private PythonAgentClient buildClient(String baseUrl, int readTimeoutSeconds) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(readTimeoutSeconds));
        RestClient.Builder builder = RestClient.builder().requestFactory(factory);
        return new PythonAgentClient(builder, objectMapper, baseUrl);
    }

    private String startServer(com.sun.net.httpserver.HttpHandler handler) throws IOException {
        mockPythonServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockPythonServer.createContext("/", handler);
        mockPythonServer.start();
        return "http://127.0.0.1:" + mockPythonServer.getAddress().getPort();
    }

    private void sendResponse(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Test
    void whenPythonIsUnavailable_throws503RetryableException() throws IOException {
        // Reserve and immediately close a local port so connection is guaranteed refused
        int unusedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            unusedPort = socket.getLocalPort();
        }

        PythonAgentClient client = buildClient("http://127.0.0.1:" + unusedPort, 2);

        PythonAgentException error = assertThrows(
                PythonAgentException.class,
                () -> client.assess("s-1", null, null)
        );

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getHttpStatus());
        assertEquals("AI_AGENT_UNAVAILABLE", error.getErrorCode());
        assertTrue(error.isRetryable());
    }

    @Test
    void whenPythonTimesOut_throws504RetryableException() throws IOException {
        String baseUrl = startServer(exchange -> {
            try {
                // Sleep longer than the 1-second test read timeout
                Thread.sleep(2500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            sendResponse(exchange, 200, "application/json", "{}");
        });

        PythonAgentClient client = buildClient(baseUrl, 1);

        PythonAgentException error = assertThrows(
                PythonAgentException.class,
                () -> client.assess("s-timeout", null, null)
        );

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, error.getHttpStatus());
        assertEquals("AI_AGENT_TIMEOUT", error.getErrorCode());
        assertTrue(error.isRetryable());
    }

    @Test
    void whenPythonReturns502LlmError_extractsDetailAndMapsToLlmUnavailable() throws IOException {
        String baseUrl = startServer(exchange ->
                sendResponse(exchange, 502, "application/json", "{\"detail\":\"LLM communication error: connection reset\"}")
        );

        PythonAgentClient client = buildClient(baseUrl, 5);

        PythonAgentException error = assertThrows(
                PythonAgentException.class,
                () -> client.assess("s-llm", null, null)
        );

        assertEquals(HttpStatus.BAD_GATEWAY, error.getHttpStatus());
        assertEquals("LLM_UNAVAILABLE", error.getErrorCode());
        assertTrue(error.isRetryable());
        assertEquals("LLM communication error: connection reset", error.getMessage());
    }

    @Test
    void whenPythonReturns429RateLimit_mapsToTooManyRequestsRetryable() throws IOException {
        String baseUrl = startServer(exchange ->
                sendResponse(exchange, 429, "application/json", "{\"detail\":\"LLM rate limit reached. Please wait a few seconds and try again.\"}")
        );

        PythonAgentClient client = buildClient(baseUrl, 5);

        PythonAgentException error = assertThrows(
                PythonAgentException.class,
                () -> client.assess("s-429", null, null)
        );

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, error.getHttpStatus());
        assertEquals("LLM_RATE_LIMITED", error.getErrorCode());
        assertTrue(error.isRetryable());
        assertEquals("LLM rate limit reached. Please wait a few seconds and try again.", error.getMessage());
    }

    @Test
    void whenPythonReturns413PayloadTooLarge_mapsToNonRetryable413() throws IOException {
        String baseUrl = startServer(exchange ->
                sendResponse(exchange, 413, "application/json", "{\"detail\":\"Uploaded CSV file exceeds the 20 MB limit.\"}")
        );

        PythonAgentClient client = buildClient(baseUrl, 5);

        PythonAgentException error = assertThrows(
                PythonAgentException.class,
                () -> client.assess("s-413", null, null)
        );

        assertEquals(413, error.getHttpStatus().value());
        assertEquals("PAYLOAD_TOO_LARGE", error.getErrorCode());
        assertFalse(error.isRetryable());
        assertEquals("Uploaded CSV file exceeds the 20 MB limit.", error.getMessage());
    }

    @Test
    void whenPythonReturnsInvalidJson_throws502InvalidAgentResponse() throws IOException {
        String baseUrl = startServer(exchange ->
                sendResponse(exchange, 200, "application/json", "<<<not valid json>>>")
        );

        PythonAgentClient client = buildClient(baseUrl, 5);

        PythonAgentException error = assertThrows(
                PythonAgentException.class,
                () -> client.assess("s-badjson", null, null)
        );

        assertEquals(HttpStatus.BAD_GATEWAY, error.getHttpStatus());
        assertEquals("INVALID_AGENT_RESPONSE", error.getErrorCode());
        assertTrue(error.isRetryable());
    }

    @TempDir
    Path tempStorageDir;

    @Test
    void whenPythonLosesSession404_serviceResyncsOnceAndCompletesAssessment() throws IOException {
        AtomicInteger uploadCalls = new AtomicInteger(0);
        AtomicInteger assessCalls = new AtomicInteger(0);

        String baseUrl = startServer(exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("POST".equals(exchange.getRequestMethod()) && "/datasets/upload".equals(path)) {
                int count = uploadCalls.incrementAndGet();
                String body = """
                        {
                          "message": "Dataset uploaded successfully.",
                          "session_id": "synced-session-%d",
                          "filename": "people.csv",
                          "row_count": 2,
                          "column_count": 2,
                          "metadata_present": false,
                          "schema_present": false
                        }
                        """.formatted(count);
                sendResponse(exchange, 200, "application/json", body);
                return;
            }

            if ("POST".equals(exchange.getRequestMethod()) && path.startsWith("/assess/")) {
                int attempt = assessCalls.incrementAndGet();
                if (attempt == 1) {
                    // Simulate Python restart / expired session on first assess attempt
                    sendResponse(exchange, 404, "application/json", "{\"detail\":\"Dataset not found for this session.\"}");
                    return;
                }
                String sessionId = path.substring("/assess/".length());
                String body = """
                        {
                          "session_id": "%s",
                          "filename": "people.csv",
                          "row_count": 2,
                          "summary": "Found 1 missing value.",
                          "findings": [
                            {
                              "id": "F1",
                              "dimension": "completeness",
                              "column": "age",
                              "issue": "Missing age value",
                              "severity": "medium",
                              "rows": [2],
                              "evidence": [""],
                              "explanation": "Row 2 is empty.",
                              "recommendation": "Review row 2.",
                              "source_tool": "assess_data_quality",
                              "origin": "deterministic_tool",
                              "verification": "verified"
                            }
                          ],
                          "rejected_findings": [],
                          "findings_per_dimension": {"completeness": 1},
                          "verification_counts": {"verified": 1, "rows_only": 0, "unverified": 0},
                          "tool_trace": [],
                          "elapsed_seconds": 0.42
                        }
                        """.formatted(sessionId);
                sendResponse(exchange, 200, "application/json", body);
                return;
            }

            sendResponse(exchange, 404, "application/json", "{\"detail\":\"Unknown endpoint\"}");
        });

        PythonAgentClient client = buildClient(baseUrl, 5);
        DatasetStorageService storageService = new DatasetStorageService(tempStorageDir.toString());
        AnalystSessionService sessionService = new AnalystSessionService(
                new InMemorySessionRepository(),
                new CsvProfilerService(),
                storageService,
                client
        );
        AiAgentService agentService = new AiAgentService(client, sessionService, storageService, objectMapper);

        MockMultipartFile csv = new MockMultipartFile(
                "dataset",
                "people.csv",
                "text/csv",
                "id,age\n1,30\n2,\n".getBytes(StandardCharsets.UTF_8)
        );

        Map<String, Object> uploaded = agentService.uploadDataset(csv, null, null);
        String sessionId = String.valueOf(uploaded.get("sessionId"));
        assertEquals(SessionStatus.READY.name(), uploaded.get("status"));
        assertEquals(1, uploadCalls.get());

        // Verify disk-backed streaming preview works without keeping CsvTable in RAM
        Map<String, Object> preview = agentService.getDatasetPreview(sessionId, 10);
        assertEquals(2, preview.get("returnedRows"));

        // First /assess gets 404 -> triggers automatic re-upload from disk -> second /assess succeeds
        PythonAgentClient.AgentAssessResponse report = agentService.assess(sessionId);

        assertEquals(2, uploadCalls.get(), "Expected initial upload plus 1 automatic re-sync upload");
        assertEquals(2, assessCalls.get(), "Expected initial 404 assess plus 1 retried assess");
        assertEquals(1, report.findings().size());
        assertEquals("deterministic_tool", report.findings().get(0).origin());
        assertEquals("verified", report.findings().get(0).verification());
        assertEquals(SessionStatus.COMPLETED.name(), agentService.getSessionStatus(sessionId).get("status"));
        assertEquals(1, agentService.listSessions().size());
        assertEquals(true, agentService.listSessions().get(0).get("hasAssessment"));
    }

    @Test
    void whenSpringBootSessionDoesNotExist_throwsSessionExpiredException() {
        PythonAgentClient client = buildClient("http://127.0.0.1:1", 2);
        DatasetStorageService storageService = new DatasetStorageService(tempStorageDir.toString());
        AnalystSessionService sessionService = new AnalystSessionService(
                new InMemorySessionRepository(),
                new CsvProfilerService(),
                storageService,
                client
        );
        AiAgentService agentService = new AiAgentService(client, sessionService, storageService, objectMapper);

        assertThrows(
                SessionExpiredException.class,
                () -> agentService.assess("non-existent-session")
        );
    }

    @Test
    void whenResyncRetryStillReturns404_removesSessionAndThrowsSessionExpiredException() throws IOException {
        AtomicInteger uploadCalls = new AtomicInteger(0);
        AtomicInteger assessCalls = new AtomicInteger(0);

        String baseUrl = startServer(exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("POST".equals(exchange.getRequestMethod()) && "/datasets/upload".equals(path)) {
                int count = uploadCalls.incrementAndGet();
                String body = """
                        {
                          "message": "Dataset uploaded successfully.",
                          "session_id": "s-%d",
                          "filename": "people.csv",
                          "row_count": 2,
                          "column_count": 2,
                          "metadata_present": false,
                          "schema_present": false
                        }
                        """.formatted(count);
                sendResponse(exchange, 200, "application/json", body);
                return;
            }
            if ("POST".equals(exchange.getRequestMethod()) && path.startsWith("/assess/")) {
                assessCalls.incrementAndGet();
                // Always return 404 even after re-sync to simulate unrecoverable session loss
                sendResponse(exchange, 404, "application/json", "{\"detail\":\"Dataset not found for this session.\"}");
                return;
            }
            sendResponse(exchange, 404, "application/json", "{\"detail\":\"Not found\"}");
        });

        PythonAgentClient client = buildClient(baseUrl, 5);
        DatasetStorageService storageService = new DatasetStorageService(tempStorageDir.toString());
        AnalystSessionService sessionService = new AnalystSessionService(
                new InMemorySessionRepository(),
                new CsvProfilerService(),
                storageService,
                client
        );
        AiAgentService agentService = new AiAgentService(client, sessionService, storageService, objectMapper);

        MockMultipartFile csv = new MockMultipartFile(
                "dataset", "people.csv", "text/csv",
                "id,age\n1,30\n2,25\n".getBytes(StandardCharsets.UTF_8)
        );
        String sessionId = String.valueOf(agentService.uploadDataset(csv, null, null).get("sessionId"));

        assertThrows(SessionExpiredException.class, () -> agentService.assess(sessionId));
        assertEquals(2, uploadCalls.get(), "Expected initial upload + 1 re-sync attempt");
        assertEquals(2, assessCalls.get(), "Expected initial assess + 1 retry");
        assertTrue(agentService.listSessions().isEmpty(), "Stale session should be removed after failed re-sync");
        assertFalse(storageService.exists(storageService.getCsvPath(sessionId)), "Disk CSV should be deleted");
    }

    @Test
    void whenDeleteDatasetCalled_removesSessionDeletesDiskFileAndNotifiesPython() throws IOException {
        AtomicInteger deleteCalls = new AtomicInteger(0);

        String baseUrl = startServer(exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("POST".equals(exchange.getRequestMethod()) && "/datasets/upload".equals(path)) {
                sendResponse(exchange, 200, "application/json", """
                        {
                          "message": "Dataset uploaded successfully.",
                          "session_id": "s-del",
                          "filename": "people.csv",
                          "row_count": 1,
                          "column_count": 2,
                          "metadata_present": false,
                          "schema_present": false
                        }
                        """);
                return;
            }
            if ("DELETE".equals(exchange.getRequestMethod()) && path.startsWith("/datasets/")) {
                deleteCalls.incrementAndGet();
                sendResponse(exchange, 200, "application/json", "{\"deleted\":true}");
                return;
            }
            sendResponse(exchange, 404, "application/json", "{\"detail\":\"Not found\"}");
        });

        PythonAgentClient client = buildClient(baseUrl, 5);
        DatasetStorageService storageService = new DatasetStorageService(tempStorageDir.toString());
        AnalystSessionService sessionService = new AnalystSessionService(
                new InMemorySessionRepository(),
                new CsvProfilerService(),
                storageService,
                client
        );
        AiAgentService agentService = new AiAgentService(client, sessionService, storageService, objectMapper);

        MockMultipartFile csv = new MockMultipartFile(
                "dataset", "people.csv", "text/csv",
                "id,age\n1,30\n".getBytes(StandardCharsets.UTF_8)
        );
        String sessionId = String.valueOf(agentService.uploadDataset(csv, null, null).get("sessionId"));
        assertTrue(storageService.exists(storageService.getCsvPath(sessionId)));

        agentService.deleteDataset(sessionId);

        assertEquals(1, deleteCalls.get(), "Expected DELETE /datasets/{sessionId} call to Python");
        assertTrue(agentService.listSessions().isEmpty(), "Session should be removed from repository");
        assertFalse(storageService.exists(storageService.getCsvPath(sessionId)), "Disk CSV should be deleted");
    }
}
