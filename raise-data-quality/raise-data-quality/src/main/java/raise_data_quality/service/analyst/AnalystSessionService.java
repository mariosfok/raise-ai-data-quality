package raise_data_quality.service.analyst;

import org.springframework.stereotype.Service;
import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.CsvProfilerService;
import raise_data_quality.service.analyst.model.AnalystSession;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AnalystSessionService {

    private static final Duration SESSION_TIMEOUT = Duration.ofMinutes(30);

    private final ConcurrentHashMap<String, AnalystSession> sessions = new ConcurrentHashMap<>();

    private final CsvProfilerService csvProfilerService;
    private final PythonAgentClient pythonAgentClient;

    public AnalystSessionService(
            CsvProfilerService csvProfilerService,
            PythonAgentClient pythonAgentClient
    ) {
        this.csvProfilerService = csvProfilerService;
        this.pythonAgentClient = pythonAgentClient;
    }

    public AnalystSession createSession(String filename, CsvTable dataset) {
        return createSession(filename, dataset, null, null, null);
    }

    public AnalystSession createSession(
            String filename,
            CsvTable dataset,
            Map<String, Object> metadata,
            Map<String, Object> schemaDefinition,
            Map<String, Object> dataQualityFindings
    ) {
        if (dataset == null) {
            throw new IllegalArgumentException("Dataset cannot be null.");
        }

        String sessionId = UUID.randomUUID().toString();
        CsvProfilerService.DatasetProfile profile = csvProfilerService.profile(filename, dataset);

        AnalystSession session = new AnalystSession(
                sessionId,
                filename,
                dataset,
                profile,
                metadata,
                schemaDefinition,
                dataQualityFindings
        );

        sessions.put(sessionId, session);
        cleanupExpiredSessions();
        return session;
    }

    public AnalystSession getSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("Session ID is required.");
        }

        cleanupExpiredSessions();

        AnalystSession session = sessions.get(sessionId);
        if (session == null) {
            throw new IllegalArgumentException("Session not found or expired.");
        }

        session.updateLastAccessed();
        return session;
    }

    public void removeSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        sessions.remove(sessionId);
    }

    /**
     * Removes sessions inactive for 30 minutes and notifies the Python agent
     * so datasets do not stay leaked in Python memory.
     */
    private void cleanupExpiredSessions() {
        Instant expirationTime = Instant.now().minus(SESSION_TIMEOUT);
        List<String> expiredIds = new ArrayList<>();

        sessions.entrySet().removeIf(entry -> {
            boolean expired = entry.getValue().getLastAccessed().isBefore(expirationTime);
            if (expired) {
                expiredIds.add(entry.getKey());
            }
            return expired;
        });

        for (String expiredId : expiredIds) {
            pythonAgentClient.deleteDatasetSafe(expiredId);
        }
    }
}
