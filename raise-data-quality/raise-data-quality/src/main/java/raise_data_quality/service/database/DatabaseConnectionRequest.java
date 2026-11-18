package raise_data_quality.service.database;

import jakarta.validation.constraints.NotBlank;

public record DatabaseConnectionRequest(
        String dbType,        // e.g. "postgresql", "mysql", "mariadb", "sqlite"
        String host,          // e.g. "localhost"
        Integer port,         // e.g. 5432 or 3306
        String databaseName,  // e.g. "research_db"
        String jdbcUrl,       // optional: overrides host/port/databaseName if provided
        @NotBlank(message = "Username is required.")
        String username,
        String password,
        String schema         // optional: e.g. "public" for PostgreSQL
) {
    public String resolvedJdbcUrl() {
        if (jdbcUrl != null && !jdbcUrl.isBlank()) {
            return jdbcUrl.trim();
        }
        if (dbType == null || dbType.isBlank()) {
            throw new IllegalArgumentException("Either 'jdbcUrl' or 'dbType' must be provided.");
        }
        String type = dbType.trim().toLowerCase();
        if ("sqlite".equals(type)) {
            if (databaseName == null || databaseName.isBlank()) {
                throw new IllegalArgumentException("Database file path is required for SQLite.");
            }
            return "jdbc:sqlite:" + databaseName.trim();
        }
        if (host == null || host.isBlank() || databaseName == null || databaseName.isBlank()) {
            throw new IllegalArgumentException("Host and databaseName are required when jdbcUrl is not provided.");
        }
        int resolvedPort = port != null ? port : defaultPort(type);
        return switch (type) {
            case "postgresql", "postgres" ->
                    "jdbc:postgresql://" + host.trim() + ":" + resolvedPort + "/" + databaseName.trim();
            case "mysql" ->
                    "jdbc:mysql://" + host.trim() + ":" + resolvedPort + "/" + databaseName.trim();
            case "mariadb" ->
                    "jdbc:mariadb://" + host.trim() + ":" + resolvedPort + "/" + databaseName.trim();
            default -> throw new IllegalArgumentException("Unsupported database type: " + dbType);
        };
    }

    private static int defaultPort(String type) {
        return switch (type) {
            case "postgresql", "postgres" -> 5432;
            case "mysql", "mariadb" -> 3306;
            default -> throw new IllegalArgumentException("Port is required for database type: " + type);
        };
    }
}