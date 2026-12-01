package raise_data_quality.service.analyst;

import org.springframework.stereotype.Service;
import raise_data_quality.service.CsvProfilerService;
import raise_data_quality.service.analyst.model.AnalystSession;
import raise_data_quality.service.analyst.model.ChatMessage;
import raise_data_quality.service.analyst.persistence.SessionRepository;
import raise_data_quality.service.csv.CsvBatchReader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AnalystSessionService {

    private static final Duration SESSION_TIMEOUT = Duration.ofMinutes(30);

    private final SessionRepository repository;
    private final CsvProfilerService csvProfilerService;
    private final DatasetStorageService storageService;
    private final PythonAgentClient pythonAgentClient;

    public AnalystSessionService(
            SessionRepository repository,
            CsvProfilerService csvProfilerService,
            DatasetStorageService storageService,
            PythonAgentClient pythonAgentClient
    ) {
        this.repository = repository;
        this.csvProfilerService = csvProfilerService;
        this.storageService = storageService;
        this.pythonAgentClient = pythonAgentClient;
    }

    /**
     * Streams the uploaded CSV directly to disk, profiles it in streaming mode, and persists
     * the session metadata/state in the configured SessionRepository (PostgreSQL or in-memory).
     */
    public AnalystSession createSession(
            String filename,
            InputStream csvStream,
            Map<String, Object> metadata,
            Map<String, Object> schemaDefinition
    ) {
        if (csvStream == null) {
            throw new IllegalArgumentException("Dataset cannot be empty.");
        }

        String sessionId = UUID.randomUUID().toString();
        Path csvPath = storageService.saveCsv(sessionId, csvStream);

        try {
            if (Files.size(csvPath) == 0) {
                storageService.deleteCsvSafe(sessionId);
                throw new IllegalArgumentException("Dataset cannot be empty.");
            }
        } catch (IOException error) {
            storageService.deleteCsvSafe(sessionId);
            throw new IllegalStateException("Could not inspect uploaded CSV size.", error);
        }

        CsvProfilerService.DatasetProfile profile;
        try (InputStream in = Files.newInputStream(csvPath);
             CsvBatchReader reader = new CsvBatchReader(in)) {
            profile = csvProfilerService.profileStreaming(
                    filename,
                    reader,
                    CsvBatchReader.DEFAULT_BATCH_SIZE
            );
        } catch (IOException error) {
            storageService.deleteCsvSafe(sessionId);
            throw new IllegalStateException("Could not profile uploaded CSV.", error);
        }

        if (profile.columns() == null || profile.columns().isEmpty()) {
            storageService.deleteCsvSafe(sessionId);
            throw new IllegalArgumentException("CSV must contain column headers.");
        }

        AnalystSession session = new AnalystSession(
                sessionId,
                filename,
                csvPath,
                profile,
                metadata,
                schemaDefinition
        );

        repository.save(session);
        cleanupExpiredSessions();
        return session;
    }

    public AnalystSession getSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("Session ID is required.");
        }

        cleanupExpiredSessions();

        AnalystSession session = repository.findById(sessionId)
                .orElseThrow(() -> new SessionExpiredException(
                        "Session not found or expired. Please upload the dataset again."
                ));

        session.updateLastAccessed();
        repository.touch(sessionId, session.getLastAccessed());
        return session;
    }

    public void saveState(AnalystSession session) {
        repository.updateState(session);
    }

    public void recordChatTurn(AnalystSession session, String userQuestion, String assistantAnswer) {
        ChatMessage userMsg = new ChatMessage("user", userQuestion);
        ChatMessage assistantMsg = new ChatMessage("assistant", assistantAnswer);
        session.addMessage(userMsg);
        session.addMessage(assistantMsg);
        repository.appendMessages(
                session.getSessionId(),
                List.of(userMsg, assistantMsg),
                session.getLastAccessed()
        );
    }

    public List<AnalystSession> listSessions() {
        cleanupExpiredSessions();
        return repository.findAll();
    }

    public void removeSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        repository.deleteById(sessionId);
        storageService.deleteCsvSafe(sessionId);
    }

    /**
     * Removes sessions inactive for 30 minutes from PostgreSQL/memory,
     * disk storage, and the Python AI Agent.
     */
    private void cleanupExpiredSessions() {
        Instant expirationTime = Instant.now().minus(SESSION_TIMEOUT);
        List<String> expiredIds = repository.deleteExpiredBefore(expirationTime);

        for (String expiredId : expiredIds) {
            storageService.deleteCsvSafe(expiredId);
            pythonAgentClient.deleteDatasetSafe(expiredId);
        }
    }
}
