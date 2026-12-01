package raise_data_quality.service.analyst.model;

/**
 * Lifecycle states of an analysis session owned by Spring Boot.
 */
public enum SessionStatus {
    CREATED,
    READY,
    ANALYZING,
    COMPLETED,
    FAILED
}
