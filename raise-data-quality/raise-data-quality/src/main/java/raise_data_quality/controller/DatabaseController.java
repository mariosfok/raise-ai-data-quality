
package raise_data_quality.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.service.AiAgentService;
import raise_data_quality.service.AiAnalysisService;
import raise_data_quality.service.CsvProfilerService;
import raise_data_quality.service.database.ByteArrayMultipartFile;
import raise_data_quality.service.database.DatabaseConnectionRequest;
import raise_data_quality.service.database.DatabaseConnectionResponse;
import raise_data_quality.service.database.DatabaseDataReaderService;
import raise_data_quality.service.database.DatabaseMetadataService;
import raise_data_quality.quality.CsvTable;

import jakarta.validation.Valid;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/database")
@CrossOrigin(origins = "http://localhost:5173")
public class DatabaseController {

    private final DatabaseMetadataService metadataService;
    private final DatabaseDataReaderService dataReaderService;
    private final CsvProfilerService profilerService;
    private final AiAnalysisService aiAnalysisService;
    private final AiAgentService aiAgentService;

    public DatabaseController(
            DatabaseMetadataService metadataService,
            DatabaseDataReaderService dataReaderService,
            CsvProfilerService profilerService,
            AiAnalysisService aiAnalysisService,
            AiAgentService aiAgentService
    ) {
        this.metadataService = metadataService;
        this.dataReaderService = dataReaderService;
        this.profilerService = profilerService;
        this.aiAnalysisService = aiAnalysisService;
        this.aiAgentService = aiAgentService;
    }

    // 1. Connect to database and retrieve metadata
    @PostMapping("/connect")
    public DatabaseConnectionResponse connect(
            @Valid @RequestBody DatabaseConnectionRequest request
    ) throws SQLException {

        return metadataService.inspectDatabase(request);
    }

    // 2. Profile a selected database table
    @PostMapping("/profile")
    public CsvProfilerService.DatasetProfile profileTable(
            @Valid @RequestBody DatabaseConnectionRequest request,
            @RequestParam("table") String tableName,
            @RequestParam(value = "limit", required = false) Integer limit
    ) throws SQLException {

        CsvTable table = dataReaderService.readTableAsCsvTable(
                request,
                tableName,
                limit
        );

        return profilerService.profile(tableName, table);
    }

    // 3. Run the complete AI Data Quality analysis
    @PostMapping("/quality-check")
    public Map<String, Object> checkTableQuality(
            @Valid @RequestBody DatabaseConnectionRequest request,
            @RequestParam("table") String tableName,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "metadataJson", required = false) String metadataJson,
            @RequestParam(value = "madmpJson", required = false) String madmpJson
    ) throws Exception {

        // Read the selected database table
        CsvTable table = dataReaderService.readTableAsCsvTable(
                request,
                tableName,
                limit
        );

        if (table.header().isEmpty()) {
            throw new IllegalArgumentException(
                    "Selected database table has no columns."
            );
        }

        // Convert database data into CSV content
        String csvContent = dataReaderService.toCsvString(table);

        byte[] csvBytes = csvContent.getBytes(StandardCharsets.UTF_8);

        // Create an in-memory MultipartFile
        MultipartFile datasetFile = new ByteArrayMultipartFile(
                "dataset",
                tableName + ".csv",
                "text/csv",
                csvBytes
        );

        // Convert optional metadata JSON into MultipartFile
        MultipartFile metadataFile = null;

        if (metadataJson != null && !metadataJson.isBlank()) {
            metadataFile = new ByteArrayMultipartFile(
                    "metadata",
                    "metadata.json",
                    "application/json",
                    metadataJson.getBytes(StandardCharsets.UTF_8)
            );
        }

        // Convert optional maDMP JSON into MultipartFile
        MultipartFile madmpFile = null;

        if (madmpJson != null && !madmpJson.isBlank()) {
            madmpFile = new ByteArrayMultipartFile(
                    "madmp",
                    "madmp.json",
                    "application/json",
                    madmpJson.getBytes(StandardCharsets.UTF_8)
            );
        }

        // Delegate the COMPLETE analysis to the existing AI pipeline
        Map<String, Object> analysis = aiAnalysisService.analyze(
                datasetFile,
                metadataFile,
                madmpFile
        );

        // Add database-specific information to the response
        Map<String, Object> response = new LinkedHashMap<>(analysis);

        response.put("source", "DATABASE");
        response.put("database", request.databaseName());
        response.put("tableName", tableName);
        response.put("rowCount", table.rows().size());

        return response;
    }

    // 4. Load a database table directly into an AI Agent session
    @PostMapping("/upload-to-agent")
    public Map<String, Object> uploadTableToAgent(
            @Valid @RequestBody DatabaseConnectionRequest request,
            @RequestParam("table") String tableName,
            @RequestParam(value = "limit", defaultValue = "1000") Integer limit
    ) throws SQLException, IOException {
        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException("Table name is required.");
        }

        CsvTable table = dataReaderService.readTableAsCsvTable(request, tableName, limit);
        if (table.header().isEmpty()) {
            throw new IllegalArgumentException("Selected database table has no columns.");
        }

        String csvContent = dataReaderService.toCsvString(table);
        MultipartFile datasetFile = new ByteArrayMultipartFile(
                "dataset",
                tableName + ".csv",
                "text/csv",
                csvContent.getBytes(StandardCharsets.UTF_8)
        );

        Map<String, Object> agentSession = aiAgentService.uploadDataset(datasetFile, null, null);

        Map<String, Object> response = new LinkedHashMap<>(agentSession);
        response.put("source", "DATABASE");
        response.put("database", request.databaseName());
        response.put("tableName", tableName);
        return response;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(
            IllegalArgumentException e
    ) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler({IllegalStateException.class, RestClientException.class})
    public ResponseEntity<Map<String, String>> handleAgentError(Exception e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", "AI Agent failed: " + e.getMessage()));
    }

    @ExceptionHandler(SQLException.class)
    public ResponseEntity<DatabaseConnectionResponse> handleSqlError(
            SQLException e
    ) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(DatabaseConnectionResponse.failure(
                        "Database error: " + e.getMessage()
                ));
    }
}
