package com.smartbusiness.platform.common.audit;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Writes redacted audit events into the current business transaction.
 */
@Component
public final class AuditWriter {

    private static final String INSERT_AUDIT_EVENT = """
            INSERT INTO audit_event (
                id, occurred_at, request_id, actor_id, entity_type, entity_id, action, outcome,
                before_json, after_json, metadata_json, request_hash, response_hash
            ) VALUES (?, UTC_TIMESTAMP(6), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final SensitiveDataSanitizer sensitiveDataSanitizer;

    AuditWriter(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            SensitiveDataSanitizer sensitiveDataSanitizer) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.sensitiveDataSanitizer = sensitiveDataSanitizer;
    }

    /**
     * Persists a redacted event. The caller must already own an active Spring transaction.
     */
    public AuditEvent record(AuditCommand command) {
        requireActiveTransaction();

        UUID id = UUID.randomUUID();
        Instant occurredAt = Instant.now();
        JsonNode before = sensitiveDataSanitizer.sanitize(command.before());
        JsonNode after = sensitiveDataSanitizer.sanitize(command.after());
        JsonNode metadata = sensitiveDataSanitizer.sanitize(command.metadata());

        jdbcTemplate.update(
                INSERT_AUDIT_EVENT,
                id.toString(),
                command.requestId(),
                command.actorId(),
                command.entityType(),
                command.entityId(),
                command.action(),
                command.outcome(),
                json(before),
                json(after),
                json(metadata),
                command.requestHash(),
                command.responseHash());

        return new AuditEvent(
                id,
                occurredAt,
                command.requestId(),
                command.actorId(),
                command.entityType(),
                command.entityId(),
                command.action(),
                command.outcome(),
                before,
                after,
                metadata,
                command.requestHash(),
                command.responseHash());
    }

    private String json(JsonNode value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Audit JSON could not be serialized", exception);
        }
    }

    private void requireActiveTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Audit events must be recorded within an active transaction");
        }
    }
}
