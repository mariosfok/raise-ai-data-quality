package raise_data_quality.service.analyst.model;

import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.CsvProfilerService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class AnalystSession {

    private final String sessionId;
    private final String filename;
    private final CsvTable dataset;
    private final CsvProfilerService.DatasetProfile profile;

    private final List<ChatMessage> history = new ArrayList<>();

    private Instant lastAccessed;

    public AnalystSession(
            String sessionId,
            String filename,
            CsvTable dataset,
            CsvProfilerService.DatasetProfile profile
    ) {
        this.sessionId = sessionId;
        this.filename = filename;
        this.dataset = dataset;
        this.profile = profile;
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