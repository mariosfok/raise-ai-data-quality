package raise_data_quality.service.analyst.model;

import raise_data_quality.service.CsvProfilerService;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Application-level analysis session owned by Spring Boot.
 * Stores only the path to the CSV file on disk (never the full CSV rows in RAM),
 * along with lightweight metadata, profile, lifecycle status, and chat history.
 */
public class AnalystSession {

    private final String sessionId;
    private final String filename;
    private final Path csvPath;
    private final CsvProfilerService.DatasetProfile profile;
    private final Map<String, Object> metadata;
    private final Map<String, Object> schemaDefinition;

    private final List<ChatMessage> history = new ArrayList<>();

    private final Instant createdAt;
    private Instant lastAccessed;
    private SessionStatus status;
    private String lastError;
    private Map<String, Object> lastAssessment;

    public AnalystSession(
            String sessionId,
            String filename,
            Path csvPath,
            CsvProfilerService.DatasetProfile profile,
            Map<String, Object> metadata,
            Map<String, Object> schemaDefinition
    ) {
        this(
                sessionId,
                filename,
                csvPath,
                profile,
                metadata,
                schemaDefinition,
                Instant.now(),
                Instant.now(),
                SessionStatus.CREATED,
                null,
                List.of(),
                null
        );
    }

    public AnalystSession(
            String sessionId,
            String filename,
            Path csvPath,
            CsvProfilerService.DatasetProfile profile,
            Map<String, Object> metadata,
            Map<String, Object> schemaDefinition,
            Instant createdAt,
            Instant lastAccessed,
            SessionStatus status,
            String lastError,
            List<ChatMessage> initialHistory,
            Map<String, Object> lastAssessment
    ) {
        this.sessionId = sessionId;
        this.filename = filename;
        this.csvPath = csvPath;
        this.profile = profile;
        this.metadata = metadata;
        this.schemaDefinition = schemaDefinition;
        this.createdAt = createdAt != null ? createdAt : Instant.now();
        this.lastAccessed = lastAccessed != null ? lastAccessed : this.createdAt;
        this.status = status != null ? status : SessionStatus.CREATED;
        this.lastError = lastError;
        if (initialHistory != null) {
            this.history.addAll(initialHistory);
        }
        this.lastAssessment = lastAssessment;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getFilename() {
        return filename;
    }

    public Path getCsvPath() {
        return csvPath;
    }

    public CsvProfilerService.DatasetProfile getProfile() {
        return profile;
    }

    public Map<String, Object> getMetadata() {
        return metadata;
    }

    public Map<String, Object> getSchemaDefinition() {
        return schemaDefinition;
    }

    public synchronized List<ChatMessage> getHistory() {
        return List.copyOf(history);
    }

    public synchronized void addMessage(ChatMessage message) {
        history.add(message);
        updateLastAccessed();
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public synchronized Instant getLastAccessed() {
        return lastAccessed;
    }

    public synchronized void updateLastAccessed() {
        lastAccessed = Instant.now();
    }

    public synchronized SessionStatus getStatus() {
        return status;
    }

    public synchronized String getLastError() {
        return lastError;
    }

    public synchronized Map<String, Object> getLastAssessment() {
        return lastAssessment;
    }

    public synchronized void markReady() {
        this.status = SessionStatus.READY;
        this.lastError = null;
        updateLastAccessed();
    }

    public synchronized void markAnalyzing() {
        this.status = SessionStatus.ANALYZING;
        this.lastError = null;
        updateLastAccessed();
    }

    public synchronized void markCompleted(Map<String, Object> assessment) {
        this.status = SessionStatus.COMPLETED;
        this.lastError = null;
        this.lastAssessment = assessment;
        updateLastAccessed();
    }

    public synchronized void markFailed(String errorMessage) {
        this.status = SessionStatus.FAILED;
        this.lastError = errorMessage;
        updateLastAccessed();
    }
}
