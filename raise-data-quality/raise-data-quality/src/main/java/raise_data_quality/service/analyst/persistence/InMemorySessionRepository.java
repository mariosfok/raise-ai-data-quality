package raise_data_quality.service.analyst.persistence;

import raise_data_quality.service.analyst.model.AnalystSession;
import raise_data_quality.service.analyst.model.ChatMessage;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight in-memory fallback implementation of SessionRepository.
 * Used when PostgreSQL is not configured (e.g. unit tests or local quick-start).
 */
public class InMemorySessionRepository implements SessionRepository {

    private final ConcurrentHashMap<String, AnalystSession> sessions = new ConcurrentHashMap<>();

    @Override
    public void save(AnalystSession session) {
        sessions.put(session.getSessionId(), session);
    }

    @Override
    public void updateState(AnalystSession session) {
        // Match SQL UPDATE semantics: only update if the session still exists
        sessions.replace(session.getSessionId(), session);
    }

    @Override
    public void appendMessages(String sessionId, List<ChatMessage> messages, Instant lastAccessed) {
        // Messages are already appended to the in-memory AnalystSession object.
    }

    @Override
    public void touch(String sessionId, Instant lastAccessed) {
        // lastAccessed is already updated on the in-memory AnalystSession object.
    }

    @Override
    public Optional<AnalystSession> findById(String sessionId) {
        return Optional.ofNullable(sessions.get(sessionId));
    }

    @Override
    public List<AnalystSession> findAll() {
        List<AnalystSession> result = new ArrayList<>(sessions.values());
        result.sort(Comparator.comparing(AnalystSession::getCreatedAt).reversed());
        return result;
    }

    @Override
    public void deleteById(String sessionId) {
        sessions.remove(sessionId);
    }

    @Override
    public List<String> deleteExpiredBefore(Instant cutoff) {
        List<String> expiredIds = new ArrayList<>();
        sessions.entrySet().removeIf(entry -> {
            boolean expired = entry.getValue().getLastAccessed().isBefore(cutoff);
            if (expired) {
                expiredIds.add(entry.getKey());
            }
            return expired;
        });
        return expiredIds;
    }
}
