package raise_data_quality.service.database;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.stereotype.Service;
import raise_data_quality.service.database.DatabaseConnectionRequest;
import raise_data_quality.quality.CsvTable;

import java.io.IOException;
import java.io.StringWriter;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

@Service
public class DatabaseDataReaderService {

    private static final int DEFAULT_MAX_ROWS = 10_000;
    private static final int QUERY_TIMEOUT_SECONDS = 30;

    private final DatabaseConnectionService connectionService;

    public DatabaseDataReaderService(DatabaseConnectionService connectionService) {
        this.connectionService = connectionService;
    }

    public CsvTable readTableAsCsvTable(
            DatabaseConnectionRequest request,
            String tableName,
            Integer limit
    ) throws SQLException {
        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException("Table name is required.");
        }

        int maxRows = (limit == null || limit <= 0)
                ? DEFAULT_MAX_ROWS
                : Math.min(limit, 100_000);

        try (Connection connection = connectionService.openReadOnlyConnection(request)) {
            DatabaseMetaData metaData = connection.getMetaData();
            String catalog = connection.getCatalog();
            String schema = resolveSchema(request, connection);

            // Verify table exists in metadata before building SQL (prevents SQL injection)
            String verifiedTableName = verifyTableExists(metaData, catalog, schema, tableName.trim());
            String quote = metaData.getIdentifierQuoteString();
            String qualifiedTable = buildQualifiedTableName(schema, verifiedTableName, quote);

            String sql = "SELECT * FROM " + qualifiedTable;

            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
                stmt.setMaxRows(maxRows);
                stmt.setFetchSize(1000);

                try (ResultSet rs = stmt.executeQuery()) {
                    ResultSetMetaData rsMeta = rs.getMetaData();
                    int columnCount = rsMeta.getColumnCount();

                    List<String> headers = new ArrayList<>(columnCount);
                    for (int c = 1; c <= columnCount; c++) {
                        headers.add(rsMeta.getColumnLabel(c));
                    }

                    List<List<String>> rows = new ArrayList<>();
                    while (rs.next()) {
                        List<String> row = new ArrayList<>(columnCount);
                        for (int c = 1; c <= columnCount; c++) {
                            Object val = rs.getObject(c);
                            row.add(val == null ? "" : val.toString().trim());
                        }
                        rows.add(row);
                    }

                    return new CsvTable(headers, rows);
                }
            }
        }
    }

    public String toCsvString(CsvTable table) throws IOException {
        StringWriter writer = new StringWriter();
        try (CSVPrinter printer = new CSVPrinter(writer, CSVFormat.RFC4180)) {
            printer.printRecord(table.header());
            for (List<String> row : table.rows()) {
                printer.printRecord(row);
            }
        }
        return writer.toString();
    }

    private String verifyTableExists(
            DatabaseMetaData metaData,
            String catalog,
            String schema,
            String requestedTable
    ) throws SQLException {
        try (ResultSet rs = metaData.getTables(catalog, schema, "%", new String[]{"TABLE", "VIEW"})) {
            while (rs.next()) {
                String actualName = rs.getString("TABLE_NAME");
                if (actualName != null && actualName.equalsIgnoreCase(requestedTable)) {
                    return actualName;
                }
            }
        }
        throw new IllegalArgumentException("Table '" + requestedTable + "' was not found in the database.");
    }

    private String buildQualifiedTableName(String schema, String tableName, String quote) {
        String q = (quote == null || quote.isBlank()) ? "\"" : quote;
        String safeTable = q + tableName.replace(q, q + q) + q;
        if (schema != null && !schema.isBlank()) {
            String safeSchema = q + schema.replace(q, q + q) + q;
            return safeSchema + "." + safeTable;
        }
        return safeTable;
    }

    private String resolveSchema(DatabaseConnectionRequest request, Connection connection) throws SQLException {
        if (request.schema() != null && !request.schema().isBlank()) {
            return request.schema().trim();
        }
        String product = connection.getMetaData().getDatabaseProductName().toLowerCase();
        if (product.contains("postgresql")) {
            return "public";
        }
        return connection.getSchema();
    }
}