package raise_data_quality.service.analyst.model;

import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.CsvProfilerService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class AnalystSession {

    private final String sessionId;
    private final String filename;
    private final CsvTable dataset;
    private final CsvProfilerService.DatasetProfile profile;
    private final Map<String, Object> metadata;
    private final Map<String, Object> schemaDefinition;
    private final Map<String, Object> dataQualityFindings;

    private final List<ChatMessage> history = new ArrayList<>();

    private Instant lastAccessed;

    public AnalystSession(
            String sessionId,
            String filename,
            CsvTable dataset,
            CsvProfilerService.DatasetProfile profile
    ) {
        this(sessionId, filename, dataset, profile, null, null, null);
    }

    public AnalystSession(
            String sessionId,
            String filename,
            CsvTable dataset,
            CsvProfilerService.DatasetProfile profile,
            Map<String, Object> metadata,
            Map<String, Object> schemaDefinition,
            Map<String, Object> dataQualityFindings
    ) {
        this.sessionId = sessionId;
        this.filename = filename;
        this.dataset = dataset;
        this.profile = profile;
        this.metadata = metadata;
        this.schemaDefinition = schemaDefinition;
        this.dataQualityFindings = dataQualityFindings;
        this.lastAccessed = Instant.now();
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getFilename() {
        return filename;
    }

    public CsvTable getDataset() {
        return dataset;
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

    public Map<String, Object> getDataQualityFindings() {
        return dataQualityFindings;
    }

    public synchronized List<ChatMessage> getHistory() {
        return List.copyOf(history);
    }

    public synchronized void addMessage(ChatMessage message) {
        history.add(message);
        updateLastAccessed();
    }

    public synchronized Instant getLastAccessed() {
        return lastAccessed;
    }

    public synchronized void updateLastAccessed() {
        lastAccessed = Instant.now();
    }
}
