package com.smartbusiness.platform.common.idempotency;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.common.api.BusinessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Coordinates retriable writes through an idempotency record owned by the current transaction.
 */
@Component
public final class IdempotencyService {

    private static final String INSERT_RECORD = """
            INSERT INTO idempotency_record (
                actor_id, route, idempotency_key, request_hash, state, created_at
            ) VALUES (?, ?, ?, ?, 'PENDING', UTC_TIMESTAMP(6))
            """;
    private static final String COMPLETE_RECORD = """
            UPDATE idempotency_record
            SET state = 'COMPLETED', result_json = ?, completed_at = UTC_TIMESTAMP(6)
            WHERE actor_id = ? AND route = ? AND idempotency_key = ? AND state = 'PENDING'
            """;
    private static final String LOCK_RECORD = """
            SELECT request_hash, state, result_json
            FROM idempotency_record
            WHERE actor_id = ? AND route = ? AND idempotency_key = ?
            FOR UPDATE
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    IdempotencyService(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Executes a JSON-producing write once, or replays the stored JSON result for a matching retry.
     */
    public JsonNode execute(
            Actor actor,
            Route route,
            IdempotencyKey key,
            RequestHash requestHash,
            Supplier<JsonNode> action) {
        return execute(actor, route, key, requestHash, JsonNode.class, action);
    }

    /**
     * Executes a write once and reconstructs a stored JSON result as a non-parameterized DTO type.
     */
    public <T> T execute(
            Actor actor,
            Route route,
            IdempotencyKey key,
            RequestHash requestHash,
            Class<T> resultType,
            Supplier<T> action) {
        Objects.requireNonNull(resultType, "resultType must not be null");
        return execute(actor, route, key, requestHash, objectMapper.getTypeFactory().constructType(resultType), action);
    }

    /**
     * Executes a write once and reconstructs a stored JSON result with its parameterized generic type.
     *
     * <p>The supplied {@link TypeReference} must be constructed by trusted server-side code, never from
     * request input. This preserves collection element and map value types during replay.</p>
     */
    public <T> T execute(
            Actor actor,
            Route route,
            IdempotencyKey key,
            RequestHash requestHash,
            TypeReference<T> resultType,
            Supplier<T> action) {
        Objects.requireNonNull(resultType, "resultType must not be null");
        return execute(actor, route, key, requestHash, objectMapper.getTypeFactory().constructType(resultType), action);
    }

    /**
     * Executes a write once and reconstructs a stored JSON result with the supplied trusted Jackson type.
     *
     * <p>The supplier's business writes and this service's record changes remain in the caller's existing
     * transaction, so a supplier failure rolls back the reservation and cannot leave a replayable success.</p>
     */
    public <T> T execute(
            Actor actor,
            Route route,
            IdempotencyKey key,
            RequestHash requestHash,
            JavaType resultType,
            Supplier<T> action) {
        requireActiveTransaction();
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(route, "route must not be null");
        Objects.requireNonNull(key, "key must not be null");
        Objects.requireNonNull(requestHash, "requestHash must not be null");
        Objects.requireNonNull(resultType, "resultType must not be null");
        Objects.requireNonNull(action, "action must not be null");

        try {
            jdbcTemplate.update(INSERT_RECORD, actor.id(), route.value(), key.value(), requestHash.value());
        } catch (DuplicateKeyException exception) {
            return replay(actor, route, key, requestHash, resultType);
        }

        T result = action.get();
        String serializedResult = serialize(result);
        int updated = jdbcTemplate.update(
                COMPLETE_RECORD,
                serializedResult,
                actor.id(),
                route.value(),
                key.value());
        if (updated != 1) {
            throw new IllegalStateException("Idempotency record was not available for completion");
        }
        return result;
    }

    private <T> T replay(
            Actor actor,
            Route route,
            IdempotencyKey key,
            RequestHash requestHash,
            JavaType resultType) {
        List<StoredRecord> records = jdbcTemplate.query(
                LOCK_RECORD,
                (resultSet, rowNumber) -> new StoredRecord(
                        resultSet.getString("request_hash"),
                        resultSet.getString("state"),
                        resultSet.getString("result_json")),
                actor.id(),
                route.value(),
                key.value());
        if (records.size() != 1) {
            throw new IllegalStateException("Idempotency record disappeared while being replayed");
        }

        StoredRecord record = records.getFirst();
        if (!record.requestHash().equalsIgnoreCase(requestHash.value())) {
            throw new BusinessException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED");
        }
        if (!"COMPLETED".equals(record.state()) || record.resultJson() == null) {
            throw new IllegalStateException("Idempotency record is not complete");
        }
        return deserialize(record.resultJson(), resultType);
    }

    private String serialize(Object result) {
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Idempotency result could not be serialized", exception);
        }
    }

    private <T> T deserialize(String serializedResult, JavaType resultType) {
        try {
            return objectMapper.readValue(serializedResult, resultType);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored idempotency result could not be deserialized", exception);
        }
    }

    private void requireActiveTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Idempotent writes require an active transaction");
        }
    }

    private record StoredRecord(String requestHash, String state, String resultJson) {
    }
}
