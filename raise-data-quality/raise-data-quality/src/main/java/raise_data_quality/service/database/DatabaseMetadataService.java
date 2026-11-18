package raise_data_quality.service.database;

import org.springframework.stereotype.Service;
import raise_data_quality.service.database.DatabaseConnectionRequest;
import raise_data_quality.service.database.DatabaseConnectionResponse;
import raise_data_quality.service.database.DatabaseConnectionResponse.ColumnSummary;
import raise_data_quality.service.database.DatabaseConnectionResponse.TableSummary;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class DatabaseMetadataService {

    private final DatabaseConnectionService connectionService;

    public DatabaseMetadataService(DatabaseConnectionService connectionService) {
        this.connectionService = connectionService;
    }

    public DatabaseConnectionResponse inspectDatabase(DatabaseConnectionRequest request) throws SQLException {
        try (Connection connection = connectionService.openReadOnlyConnection(request)) {
            DatabaseMetaData metaData = connection.getMetaData();
            String catalog = connection.getCatalog();
            String schema = resolveSchema(request, connection);

            List<TableSummary> tables = new ArrayList<>();
            try (ResultSet rs = metaData.getTables(catalog, schema, "%", new String[]{"TABLE", "VIEW"})) {
                while (rs.next()) {
                    String tableName = rs.getString("TABLE_NAME");
                    String tableType = rs.getString("TABLE_TYPE");
                    List<ColumnSummary> columns = readColumns(metaData, catalog, schema, tableName);
                    tables.add(new TableSummary(tableName, tableType, columns));
                }
            }

            return new DatabaseConnectionResponse(
                    true,
                    metaData.getDatabaseProductName(),
                    metaData.getDatabaseProductVersion(),
                    catalog,
                    schema,
                    tables,
                    "Connected successfully. Found " + tables.size() + " table(s)."
            );
        }
    }

    private List<ColumnSummary> readColumns(
            DatabaseMetaData metaData,
            String catalog,
            String schema,
            String tableName
    ) throws SQLException {
        Set<String> primaryKeys = new HashSet<>();
        try (ResultSet pkRs = metaData.getPrimaryKeys(catalog, schema, tableName)) {
            while (pkRs.next()) {
                primaryKeys.add(pkRs.getString("COLUMN_NAME"));
            }
        }

        List<ColumnSummary> columns = new ArrayList<>();
        try (ResultSet colRs = metaData.getColumns(catalog, schema, tableName, "%")) {
            while (colRs.next()) {
                String colName = colRs.getString("COLUMN_NAME");
                String typeName = colRs.getString("TYPE_NAME");
                int nullableFlag = colRs.getInt("NULLABLE");
                boolean nullable = nullableFlag != DatabaseMetaData.columnNoNulls;
                columns.add(new ColumnSummary(
                        colName,
                        typeName,
                        nullable,
                        primaryKeys.contains(colName)
                ));
            }
        }
        return columns;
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