package raise_data_quality.service.database;

import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

@Service
public class DatabaseConnectionService {

    private static final int LOGIN_TIMEOUT_SECONDS = 10;

    public Connection openReadOnlyConnection(DatabaseConnectionRequest request) throws SQLException {
        String url = request.resolvedJdbcUrl();
        validateJdbcUrl(url);

        DriverManager.setLoginTimeout(LOGIN_TIMEOUT_SECONDS);

        Properties props = new Properties();
        if (request.username() != null && !request.username().isBlank()) {
            props.setProperty("user", request.username().trim());
        }
        if (request.password() != null) {
            props.setProperty("password", request.password());
        }

        Connection connection = DriverManager.getConnection(url, props);
        try {
            connection.setReadOnly(true);
        } catch (SQLException ignored) {
            // Some JDBC drivers (e.g. SQLite) do not support setReadOnly after connect
        }
        return connection;
    }

    public boolean testConnection(DatabaseConnectionRequest request) throws SQLException {
        try (Connection connection = openReadOnlyConnection(request)) {
            return connection.isValid(5);
        }
    }

    private void validateJdbcUrl(String url) {
        if (!url.startsWith("jdbc:")) {
            throw new IllegalArgumentException("Invalid JDBC URL: must start with 'jdbc:'.");
        }
        // Restrict to known safe relational JDBC subprotocols
        boolean allowed = url.startsWith("jdbc:postgresql:")
                || url.startsWith("jdbc:mysql:")
                || url.startsWith("jdbc:mariadb:")
                || url.startsWith("jdbc:sqlite:")
                || url.startsWith("jdbc:h2:");
        if (!allowed) {
            throw new IllegalArgumentException("Unsupported or disallowed JDBC driver in URL.");
        }
    }
}