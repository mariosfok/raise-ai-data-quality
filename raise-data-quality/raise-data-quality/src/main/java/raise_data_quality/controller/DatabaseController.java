
package raise_data_quality.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import raise_data_quality.dto.ApiErrorResponse;
import raise_data_quality.service.AiAgentService;
import raise_data_quality.service.CsvProfilerService;
import raise_data_quality.service.analyst.PythonAgentException;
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
    private final AiAgentService aiAgentService;

    public DatabaseController(
            DatabaseMetadataService metadataService,
            DatabaseDataReaderService dataReaderService,
            CsvProfilerService profilerService,
            AiAgentService aiAgentService
    ) {
        this.metadataService = metadataService;
        this.dataReaderService = dataReaderService;
        this.profilerService = profilerService;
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

        // Delegate the COMPLETE analysis to the Python AI Agent (single LLM gateway):
        // 1) Store CSV on disk + persist session + stream raw CSV to Python
        Map<String, Object> uploaded = aiAgentService.uploadDataset(
                datasetFile,
                metadataFile,
                madmpFile
        );
        String sessionId = String.valueOf(uploaded.get("sessionId"));

        // 2) Run the 3-phase autonomous data quality assessment in Python
        Map<String, Object> assessment = aiAgentService.assessAsMap(sessionId);

        // Add database-specific metadata and sessionId (so the user can also chat about this table)
        Map<String, Object> response = new LinkedHashMap<>(assessment);
        response.put("sessionId", sessionId);
        response.put("source", "DATABASE");
        response.put("database", request.databaseName());
        response.put("tableName", tableName);
        response.put("rowCount", table.rows().size());

        return response;
    }

    @ExceptionHandler(PythonAgentException.class)
    public ResponseEntity<ApiErrorResponse> handlePythonAgentError(PythonAgentException e) {
        return ResponseEntity.status(e.getHttpStatus())
                .body(new ApiErrorResponse(e.getErrorCode(), e.getMessage(), e.getSource(), e.isRetryable()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(
            IllegalArgumentException e
    ) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", e.getMessage()));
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
