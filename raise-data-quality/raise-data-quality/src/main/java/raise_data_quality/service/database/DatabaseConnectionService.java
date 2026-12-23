package raise_data_quality.service.database;

import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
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

    // Block JDBC parameters that can trigger local file reads, script execution, or deserialization
    private static final List<String> DISALLOWED_JDBC_PARAMS = List.of(
            "allowloadlocalinfile",
            "autodeserialize",
            "socketfactory",
            "queryinterceptors",
            "statementinterceptors",
            "init=",
            "sslfactory"
    );

    private void validateJdbcUrl(String url) {
        if (!url.startsWith("jdbc:")) {
            throw new IllegalArgumentException("Invalid JDBC URL: must start with 'jdbc:'.");
        }
        // Check a lowercased copy so mixed-case parameters cannot bypass validation
        String lower = url.toLowerCase(Locale.ROOT);
        // Allow only network relational databases (no local-file drivers like sqlite or h2)
        boolean allowed = lower.startsWith("jdbc:postgresql://")
                || lower.startsWith("jdbc:mysql://")
                || lower.startsWith("jdbc:mariadb://");
        if (!allowed) {
            throw new IllegalArgumentException("Unsupported or disallowed JDBC driver in URL.");
        }
        for (String param : DISALLOWED_JDBC_PARAMS) {
            if (lower.contains(param)) {
                throw new IllegalArgumentException("JDBC URL contains a disallowed connection parameter.");
            }
        }
    }
}