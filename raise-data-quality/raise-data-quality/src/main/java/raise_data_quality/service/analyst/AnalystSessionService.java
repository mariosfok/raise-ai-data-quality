package raise_data_quality.service.analyst;

import org.springframework.stereotype.Service;
import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.CsvProfilerService;
import raise_data_quality.service.analyst.model.AnalystSession;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AnalystSessionService {

    private static final Duration SESSION_TIMEOUT =
            Duration.ofMinutes(30);

    private final ConcurrentHashMap<String, AnalystSession> sessions =
            new ConcurrentHashMap<>();

    private final CsvProfilerService csvProfilerService;

    public AnalystSessionService(
            CsvProfilerService csvProfilerService
    ) {
        this.csvProfilerService = csvProfilerService;
    }

    /**
     * Creates a new analyst session for an uploaded CSV.
     */
    public AnalystSession createSession(
            String filename,
            CsvTable dataset
    ) {
        if (dataset == null) {
            throw new IllegalArgumentException(
                    "Dataset cannot be null."
            );
        }

        String sessionId = UUID.randomUUID().toString();

        CsvProfilerService.DatasetProfile profile =
                csvProfilerService.profile(filename, dataset);

        AnalystSession session = new AnalystSession(
                sessionId,
                filename,
                dataset,
                profile
        );

        sessions.put(sessionId, session);

        cleanupExpiredSessions();

        return session;
    }

    /**
     * Retrieves an existing session and updates its activity time.
     */
    public AnalystSession getSession(String sessionId) {

        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException(
                    "Session ID is required."
            );
        }

        cleanupExpiredSessions();

        AnalystSession session = sessions.get(sessionId);

        if (session == null) {
            throw new IllegalArgumentException(
                    "Session not found or expired."
            );
        }

        session.updateLastAccessed();

        return session;
    }

    /**
     * Removes a session.
     */
    public void removeSession(String sessionId) {

        if (sessionId == null || sessionId.isBlank()) {
            return;
        }

        sessions.remove(sessionId);
    }

    /**
     * Removes sessions that have been inactive for 30 minutes.
     */
    private void cleanupExpiredSessions() {

        Instant expirationTime =
                Instant.now().minus(SESSION_TIMEOUT);

        sessions.entrySet().removeIf(entry ->
                entry.getValue()
                        .getLastAccessed()
                        .isBefore(expirationTime)
        );
    }
}