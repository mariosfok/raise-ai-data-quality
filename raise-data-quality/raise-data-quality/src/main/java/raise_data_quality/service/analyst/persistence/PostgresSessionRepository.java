package raise_data_quality.service.analyst.persistence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import raise_data_quality.service.CsvProfilerService;
import raise_data_quality.service.analyst.model.AnalystSession;
import raise_data_quality.service.analyst.model.ChatMessage;
import raise_data_quality.service.analyst.model.SessionStatus;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * PostgreSQL JDBC implementation of SessionRepository.
 * Persists session metadata, lifecycle status, last assessment, and chat history
 * across Spring Boot restarts while CSV files remain stored on disk.
 */
public class PostgresSessionRepository implements SessionRepository {

    private static final Logger log = LoggerFactory.getLogger(PostgresSessionRepository.class);

    private final String jdbcUrl;
    private final String username;
    private final String password;
    private final ObjectMapper objectMapper;

    public PostgresSessionRepository(
            String jdbcUrl,
            String username,
            String password,
            ObjectMapper objectMapper
    ) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        this.objectMapper = objectMapper;
        initSchema();
    }

    private Connection openConnection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, username, password);
    }

    /**
     * Automatically creates the relational tables on startup if they do not exist yet.
     */
    private void initSchema() {
        String createSessionsTable = """
                CREATE TABLE IF NOT EXISTS analysis_sessions (
                    session_id VARCHAR(64) PRIMARY KEY,
                    filename VARCHAR(255) NOT NULL,
                    csv_path TEXT NOT NULL,
                    status VARCHAR(32) NOT NULL,
                    last_error TEXT,
                    profile_json TEXT,
                    metadata_json TEXT,
                    schema_json TEXT,
                    last_assessment_json TEXT,
                    created_at TIMESTAMPTZ NOT NULL,
                    last_accessed TIMESTAMPTZ NOT NULL
                )
                """;

        String createMessagesTable = """
                CREATE TABLE IF NOT EXISTS chat_messages (
                    id BIGSERIAL PRIMARY KEY,
                    session_id VARCHAR(64) NOT NULL
                        REFERENCES analysis_sessions(session_id) ON DELETE CASCADE,
                    role VARCHAR(16) NOT NULL,
                    content TEXT NOT NULL,
                    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
                )
                """;

        try (Connection conn = openConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute(createSessionsTable);
            stmt.execute(createMessagesTable);
            log.info("PostgreSQL session persistence tables initialized.");
        } catch (SQLException error) {
            throw new IllegalStateException(
                    "Could not initialize PostgreSQL session persistence tables: " + error.getMessage(),
                    error
            );
        }
    }

    @Override
    public void save(AnalystSession session) {
        String sql = """
                INSERT INTO analysis_sessions (
                    session_id, filename, csv_path, status, last_error,
                    profile_json, metadata_json, schema_json, last_assessment_json,
                    created_at, last_accessed
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (session_id) DO UPDATE SET
                    status = EXCLUDED.status,
                    last_error = EXCLUDED.last_error,
                    last_assessment_json = EXCLUDED.last_assessment_json,
                    last_accessed = EXCLUDED.last_accessed
                """;

        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, session.getSessionId());
            ps.setString(2, session.getFilename());
            ps.setString(3, session.getCsvPath().toString());
            ps.setString(4, session.getStatus().name());
            ps.setString(5, session.getLastError());
            ps.setString(6, toJson(session.getProfile()));
            ps.setString(7, toJson(session.getMetadata()));
            ps.setString(8, toJson(session.getSchemaDefinition()));
            ps.setString(9, toJson(session.getLastAssessment()));
            ps.setTimestamp(10, Timestamp.from(session.getCreatedAt()));
            ps.setTimestamp(11, Timestamp.from(session.getLastAccessed()));
            ps.executeUpdate();
        } catch (SQLException error) {
            throw new IllegalStateException("Could not save session to PostgreSQL.", error);
        }
    }

    @Override
    public void updateState(AnalystSession session) {
        String sql = """
                UPDATE analysis_sessions
                SET status = ?, last_error = ?, last_assessment_json = ?, last_accessed = ?
                WHERE session_id = ?
                """;

        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, session.getStatus().name());
            ps.setString(2, session.getLastError());
            ps.setString(3, toJson(session.getLastAssessment()));
            ps.setTimestamp(4, Timestamp.from(session.getLastAccessed()));
            ps.setString(5, session.getSessionId());
            ps.executeUpdate();
        } catch (SQLException error) {
            throw new IllegalStateException("Could not update session state in PostgreSQL.", error);
        }
    }

    @Override
    public void appendMessages(String sessionId, List<ChatMessage> messages, Instant lastAccessed) {
        if (messages == null || messages.isEmpty()) {
            return;
        }
        String insertSql = "INSERT INTO chat_messages (session_id, role, content) VALUES (?, ?, ?)";
        String touchSql = "UPDATE analysis_sessions SET last_accessed = ? WHERE session_id = ?";

        try (Connection conn = openConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement insertPs = conn.prepareStatement(insertSql);
                 PreparedStatement touchPs = conn.prepareStatement(touchSql)) {
                for (ChatMessage msg : messages) {
                    insertPs.setString(1, sessionId);
                    insertPs.setString(2, msg.role());
                    insertPs.setString(3, msg.content());
                    insertPs.addBatch();
                }
                insertPs.executeBatch();

                touchPs.setTimestamp(1, Timestamp.from(lastAccessed));
                touchPs.setString(2, sessionId);
                touchPs.executeUpdate();
                conn.commit();
            } catch (SQLException inner) {
                conn.rollback();
                throw inner;
            }
        } catch (SQLException error) {
            throw new IllegalStateException("Could not save chat messages to PostgreSQL.", error);
        }
    }

    @Override
    public void touch(String sessionId, Instant lastAccessed) {
        String sql = "UPDATE analysis_sessions SET last_accessed = ? WHERE session_id = ?";
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.from(lastAccessed));
            ps.setString(2, sessionId);
            ps.executeUpdate();
        } catch (SQLException error) {
            log.warn("Could not update last_accessed for session {}: {}", sessionId, error.getMessage());
        }
    }

    @Override
    public Optional<AnalystSession> findById(String sessionId) {
        String sql = "SELECT * FROM analysis_sessions WHERE session_id = ?";
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, sessionId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                List<ChatMessage> history = loadHistory(conn, sessionId);
                return Optional.of(mapRow(rs, history));
            }
        } catch (SQLException error) {
            throw new IllegalStateException("Could not load session from PostgreSQL.", error);
        }
    }

    @Override
    public List<AnalystSession> findAll() {
        String sql = "SELECT * FROM analysis_sessions ORDER BY created_at DESC";
        List<AnalystSession> results = new ArrayList<>();
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String sid = rs.getString("session_id");
                List<ChatMessage> history = loadHistory(conn, sid);
                results.add(mapRow(rs, history));
            }
            return results;
        } catch (SQLException error) {
            throw new IllegalStateException("Could not list sessions from PostgreSQL.", error);
        }
    }

    @Override
    public void deleteById(String sessionId) {
        String sql = "DELETE FROM analysis_sessions WHERE session_id = ?";
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, sessionId);
            ps.executeUpdate();
        } catch (SQLException error) {
            throw new IllegalStateException("Could not delete session from PostgreSQL.", error);
        }
    }

    @Override
    public List<String> deleteExpiredBefore(Instant cutoff) {
        String sql = "DELETE FROM analysis_sessions WHERE last_accessed < ? RETURNING session_id";
        List<String> expiredIds = new ArrayList<>();
        try (Connection conn = openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.from(cutoff));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    expiredIds.add(rs.getString("session_id"));
                }
            }
            return expiredIds;
        } catch (SQLException error) {
            log.warn("Could not clean expired sessions in PostgreSQL: {}", error.getMessage());
            return List.of();
        }
    }

    private List<ChatMessage> loadHistory(Connection conn, String sessionId) throws SQLException {
        String sql = "SELECT role, content FROM chat_messages WHERE session_id = ? ORDER BY id ASC";
        List<ChatMessage> history = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, sessionId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    history.add(new ChatMessage(rs.getString("role"), rs.getString("content")));
                }
            }
        }
        return history;
    }

    @SuppressWarnings("unchecked")
    private AnalystSession mapRow(ResultSet rs, List<ChatMessage> history) throws SQLException {
        String sessionId = rs.getString("session_id");
        String filename = rs.getString("filename");
        Path csvPath = Path.of(rs.getString("csv_path"));
        SessionStatus status = SessionStatus.valueOf(rs.getString("status"));
        String lastError = rs.getString("last_error");

        CsvProfilerService.DatasetProfile profile =
                fromJson(rs.getString("profile_json"), CsvProfilerService.DatasetProfile.class);
        Map<String, Object> metadata = fromJson(rs.getString("metadata_json"), Map.class);
        Map<String, Object> schema = fromJson(rs.getString("schema_json"), Map.class);
        Map<String, Object> lastAssessment = fromJson(rs.getString("last_assessment_json"), Map.class);

        Instant createdAt = rs.getTimestamp("created_at").toInstant();
        Instant lastAccessed = rs.getTimestamp("last_accessed").toInstant();

        return new AnalystSession(
                sessionId,
                filename,
                csvPath,
                profile,
                metadata,
                schema,
                createdAt,
                lastAccessed,
                status,
                lastError,
                history,
                lastAssessment
        );
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException error) {
            throw new IllegalStateException("Could not serialize session field to JSON.", error);
        }
    }

    private <T> T fromJson(String json, Class<T> type) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (JacksonException error) {
            throw new IllegalStateException("Could not deserialize session field from JSON.", error);
        }
    }
}
