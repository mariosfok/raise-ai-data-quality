package raise_data_quality.service.analyst;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import raise_data_quality.service.csv.CsvBatchReader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stores uploaded CSV files on local disk instead of keeping full datasets in Java RAM.
 * Supports streaming previews so Spring Boot never has to load an entire CSV into memory.
 */
@Service
public class DatasetStorageService {

    private static final Logger log = LoggerFactory.getLogger(DatasetStorageService.class);
    private static final String CSV_FILENAME = "dataset.csv";

    private final Path rootDir;

    public DatasetStorageService(
            @Value("${storage.sessions-dir:storage/sessions}") String sessionsDir
    ) {
        this.rootDir = Path.of(sessionsDir).toAbsolutePath().normalize();
    }

    /**
     * Streams an uploaded CSV directly to storage/sessions/{sessionId}/dataset.csv
     * without loading the entire file into a byte[] in Java RAM.
     */
    public Path saveCsv(String sessionId, InputStream csvStream) {
        try {
            Path sessionDir = resolveSessionDir(sessionId);
            Files.createDirectories(sessionDir);
            Path csvPath = sessionDir.resolve(CSV_FILENAME);
            Files.copy(csvStream, csvPath, StandardCopyOption.REPLACE_EXISTING);
            return csvPath;
        } catch (IOException error) {
            throw new IllegalStateException("Could not save uploaded CSV to disk.", error);
        }
    }

    public Path getCsvPath(String sessionId) {
        return resolveSessionDir(sessionId).resolve(CSV_FILENAME);
    }

    public boolean exists(Path csvPath) {
        return csvPath != null && Files.exists(csvPath);
    }

    /**
     * Streams only the header and the first `limit` data rows from disk for UI table preview.
     */
    public PreviewResult readPreview(Path csvPath, int limit) {
        if (!exists(csvPath)) {
            throw new SessionExpiredException(
                    "Dataset file is no longer available on disk. Please upload the dataset again."
            );
        }

        int safeLimit = Math.max(1, Math.min(limit, 500));
        try (InputStream in = Files.newInputStream(csvPath);
             CsvBatchReader reader = new CsvBatchReader(in)) {

            List<String> headers = reader.getHeaders();
            List<Map<String, Object>> previewRows = new ArrayList<>();
            int rowNumber = 0;

            List<CsvBatchReader.CsvRow> batch = reader.readBatch(safeLimit);
            for (CsvBatchReader.CsvRow row : batch) {
                rowNumber++;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("rowNumber", rowNumber);
                item.put("values", row.values());
                previewRows.add(item);
            }
            return new PreviewResult(headers, previewRows);
        } catch (IOException error) {
            throw new IllegalStateException("Could not read dataset preview from disk.", error);
        }
    }

    /**
     * Best-effort deletion of the session CSV file and directory.
     */
    public void deleteCsvSafe(String sessionId) {
        try {
            Path sessionDir = resolveSessionDir(sessionId);
            Path csvPath = sessionDir.resolve(CSV_FILENAME);
            Files.deleteIfExists(csvPath);
            Files.deleteIfExists(sessionDir);
        } catch (IOException error) {
            log.warn("Could not delete stored CSV for session {}: {}", sessionId, error.getMessage());
        }
    }

    private Path resolveSessionDir(String sessionId) {
        // Prevent path traversal by sanitizing the session ID
        String safeId = sessionId.replaceAll("[^a-zA-Z0-9._-]", "_");
        return rootDir.resolve(safeId).normalize();
    }

    public record PreviewResult(
            List<String> columns,
            List<Map<String, Object>> rows
    ) {}
}
