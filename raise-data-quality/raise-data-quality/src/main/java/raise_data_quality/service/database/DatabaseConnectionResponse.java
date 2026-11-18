package raise_data_quality.service.database;

import java.util.List;

public record DatabaseConnectionResponse(
        boolean connected,
        String databaseProductName,
        String databaseProductVersion,
        String catalog,
        String schema,
        List<TableSummary> tables,
        String message
) {
    public record ColumnSummary(
            String name,
            String dataType,
            boolean nullable,
            boolean primaryKey
    ) {}

    public record TableSummary(
            String tableName,
            String tableType,
            List<ColumnSummary> columns
    ) {}

    public static DatabaseConnectionResponse failure(String message) {
        return new DatabaseConnectionResponse(false, null, null, null, null, List.of(), message);
    }
}