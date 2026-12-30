package dev.terraprime.codeintel.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public class ProcessedEventRepository {

    private final JdbcTemplate jdbcTemplate;

    public ProcessedEventRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Atomically marks an event ID as processed for consumer idempotency.
     * Returns true if newly marked, false if already processed previously.
     */
    public boolean tryMarkProcessed(UUID eventId) {
        int inserted = jdbcTemplate.update(
                "INSERT INTO code_intel.processed_events (event_id) VALUES (?) ON CONFLICT (event_id) DO NOTHING",
                eventId);
        return inserted == 1;
    }
}