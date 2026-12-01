package raise_data_quality.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import raise_data_quality.service.analyst.persistence.InMemorySessionRepository;
import raise_data_quality.service.analyst.persistence.PostgresSessionRepository;
import raise_data_quality.service.analyst.persistence.SessionRepository;
import tools.jackson.databind.ObjectMapper;

/**
 * Selects PostgreSQL persistence when `session.db.url` is configured,
 * otherwise falls back cleanly to InMemorySessionRepository.
 */
@Configuration
public class SessionPersistenceConfig {

    private static final Logger log = LoggerFactory.getLogger(SessionPersistenceConfig.class);

    @Bean
    public SessionRepository sessionRepository(
            @Value("${session.db.url:}") String jdbcUrl,
            @Value("${session.db.username:postgres}") String username,
            @Value("${session.db.password:postgres}") String password,
            ObjectMapper objectMapper
    ) {
        if (jdbcUrl != null && !jdbcUrl.isBlank()) {
            log.info("Using PostgreSQL SessionRepository at {}", jdbcUrl);
            return new PostgresSessionRepository(jdbcUrl, username, password, objectMapper);
        }
        log.info("session.db.url is not set; using InMemorySessionRepository fallback.");
        return new InMemorySessionRepository();
    }
}
