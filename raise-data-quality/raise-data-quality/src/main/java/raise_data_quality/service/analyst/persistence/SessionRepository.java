package raise_data_quality.service.analyst.persistence;

import raise_data_quality.service.analyst.model.AnalystSession;
import raise_data_quality.service.analyst.model.ChatMessage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Storage contract for application-level analysis sessions and chat history.
 * Implemented by PostgresSessionRepository (production/thesis) and
 * InMemorySessionRepository (fallback/tests).
 */
public interface SessionRepository {

    void save(AnalystSession session);

    void updateState(AnalystSession session);

    void appendMessages(String sessionId, List<ChatMessage> messages, Instant lastAccessed);

    void touch(String sessionId, Instant lastAccessed);

    Optional<AnalystSession> findById(String sessionId);

    List<AnalystSession> findAll();

    void deleteById(String sessionId);

    /**
     * Deletes sessions whose lastAccessed timestamp is before `cutoff`
     * and returns their session IDs so disk files and Python memory can be cleaned up.
     */
    List<String> deleteExpiredBefore(Instant cutoff);
}
