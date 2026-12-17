package com.smartbusiness.platform.common;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.audit.AuditCommand;
import com.smartbusiness.platform.common.audit.AuditWriter;
import com.smartbusiness.platform.common.idempotency.Actor;
import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.IdempotencyService;
import com.smartbusiness.platform.common.idempotency.RequestHash;
import com.smartbusiness.platform.common.idempotency.Route;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

@SpringBootTest
@Import(PlatformFoundationIT.TransactionalOperationsConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class PlatformFoundationIT {

    private static final Actor ACTOR = new Actor("user-42");
    private static final Route ROUTE = new Route("/api/v1/contracts");
    private static final RequestHash REQUEST_HASH = new RequestHash("a".repeat(64));

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withUsername("platform_test")
            .withPassword("platform_test_password")
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("grant-performance-schema.sql"),
                    "/docker-entrypoint-initdb.d/10-grant-performance-schema.sql");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TransactionalOperations transactionalOperations;

    @Autowired
    private IdempotencyService idempotencyService;

    @Test
    void migratesEmptyMysqlDatabaseWithAuditAndIdempotencyTables() {
        Integer auditEventTableCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name = 'audit_event'
                """, Integer.class);
        Integer idempotencyRecordTableCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name = 'idempotency_record'
                """, Integer.class);
        List<String> idempotencyKeyCollations = jdbcTemplate.queryForList("""
                SELECT collation_name
                FROM information_schema.columns
                WHERE table_schema = DATABASE()
                  AND table_name = 'idempotency_record'
                  AND column_name IN ('actor_id', 'route', 'idempotency_key')
                ORDER BY field(column_name, 'actor_id', 'route', 'idempotency_key')
                """, String.class);

        assertEquals(1, auditEventTableCount);
        assertEquals(1, idempotencyRecordTableCount);
        assertEquals(List.of("utf8mb4_bin", "utf8mb4_bin", "utf8mb4_bin"), idempotencyKeyCollations);
    }

    @Test
    void redactsSensitiveFieldsBeforeWritingAnAuditEvent() throws Exception {
        transactionalOperations.recordAuditEvent();

        String storedJson = jdbcTemplate.queryForObject("""
                SELECT CONCAT(before_json, after_json, metadata_json)
                FROM audit_event
                WHERE entity_id = 'contract-42'
                """, String.class);

        assertNotNull(storedJson);
        assertFalse(storedJson.contains("password-value"));
        assertFalse(storedJson.contains("Bearer unsafe-token"));
        assertFalse(storedJson.contains("session-cookie-value"));
        assertFalse(storedJson.contains("csrf-value"));
        assertFalse(storedJson.contains("xsrf-value"));
        assertFalse(storedJson.contains("session-id-value"));
        assertFalse(storedJson.contains("full-api-key-value"));
        assertFalse(storedJson.contains("private-key-value"));
        assertFalse(storedJson.contains("nested-secret-value"));
        assertFalse(storedJson.contains("array-session-value"));
    }

    @Test
    void replaysCompletedResultWithoutExecutingSupplierAgain() {
        IdempotencyKey key = keyFor("replay-string");
        AtomicInteger supplierCalls = new AtomicInteger();

        String first = transactionalOperations.execute(key, REQUEST_HASH, String.class, () -> {
            supplierCalls.incrementAndGet();
            return "contract-created";
        });
        String replay = transactionalOperations.execute(key, REQUEST_HASH, String.class, () -> {
            supplierCalls.incrementAndGet();
            return "must-not-run";
        });

        assertEquals("contract-created", first);
        assertEquals(first, replay);
        assertEquals(1, supplierCalls.get());
        assertEquals(1, idempotencyRecordCount(key));
    }

    @Test
    void rejectsReusedKeyWhenRequestHashDiffers() {
        IdempotencyKey key = keyFor("reused-hash");
        AtomicInteger supplierCalls = new AtomicInteger();
        transactionalOperations.execute(key, REQUEST_HASH, String.class, () -> {
            supplierCalls.incrementAndGet();
            return "contract-created";
        });

        BusinessException exception = assertThrows(BusinessException.class,
                () -> transactionalOperations.execute(key, new RequestHash("b".repeat(64)), String.class, () -> {
                    supplierCalls.incrementAndGet();
                    return "must-not-run";
                }));

        assertEquals("IDEMPOTENCY_KEY_REUSED", exception.code());
        assertEquals(HttpStatus.CONFLICT, exception.status());
        assertEquals(1, supplierCalls.get());
    }

    @Test
    void treatsCaseDistinctIdempotencyKeysAsIndependentOperations() {
        AtomicInteger supplierCalls = new AtomicInteger();
        IdempotencyKey upperCaseKey = new IdempotencyKey("Retry-Key");
        IdempotencyKey lowerCaseKey = new IdempotencyKey("retry-key");

        String upperCaseResult = transactionalOperations.execute(upperCaseKey, REQUEST_HASH, String.class, () -> {
            supplierCalls.incrementAndGet();
            return "upper-case-operation";
        });
        String lowerCaseResult = transactionalOperations.execute(lowerCaseKey, REQUEST_HASH, String.class, () -> {
            supplierCalls.incrementAndGet();
            return "lower-case-operation";
        });

        assertEquals("upper-case-operation", upperCaseResult);
        assertEquals("lower-case-operation", lowerCaseResult);
        assertEquals(2, supplierCalls.get());
        assertEquals(1, idempotencyRecordCount(upperCaseKey));
        assertEquals(1, idempotencyRecordCount(lowerCaseKey));
    }

    @Test
    void replaysParameterizedMapWithoutLosingDtoValues() {
        IdempotencyKey key = keyFor("replay-map");
        TypeReference<Map<String, ResultDto>> resultType = new TypeReference<>() {
        };
        Map<String, ResultDto> expected = Map.of("primary", new ResultDto("contract-42", "CREATED"));
        AtomicInteger supplierCalls = new AtomicInteger();

        Map<String, ResultDto> first = transactionalOperations.execute(key, REQUEST_HASH, resultType, () -> {
            supplierCalls.incrementAndGet();
            return expected;
        });
        Map<String, ResultDto> replay = transactionalOperations.execute(key, REQUEST_HASH, resultType, () -> {
            supplierCalls.incrementAndGet();
            return Map.of("primary", new ResultDto("must-not", "RUN"));
        });

        assertEquals(expected, first);
        assertEquals(expected, replay);
        assertEquals(ResultDto.class, replay.get("primary").getClass());
        assertEquals(1, supplierCalls.get());
    }

    @Test
    void replaysParameterizedListWithoutLosingDtoValues() {
        IdempotencyKey key = keyFor("replay-list");
        TypeReference<List<ResultDto>> resultType = new TypeReference<>() {
        };
        List<ResultDto> expected = List.of(new ResultDto("contract-42", "CREATED"));
        AtomicInteger supplierCalls = new AtomicInteger();

        List<ResultDto> first = transactionalOperations.execute(key, REQUEST_HASH, resultType, () -> {
            supplierCalls.incrementAndGet();
            return expected;
        });
        List<ResultDto> replay = transactionalOperations.execute(key, REQUEST_HASH, resultType, () -> {
            supplierCalls.incrementAndGet();
            return List.of(new ResultDto("must-not", "RUN"));
        });

        assertEquals(expected, first);
        assertEquals(expected, replay);
        assertEquals(ResultDto.class, replay.getFirst().getClass());
        assertEquals(1, supplierCalls.get());
    }

    @Test
    void replaysJsonNodeResultsWithoutExecutingSupplierAgain() {
        IdempotencyKey key = keyFor("replay-json");
        AtomicInteger supplierCalls = new AtomicInteger();
        JsonNode expected = objectMapper.createObjectNode().put("id", "contract-42").put("status", "CREATED");

        JsonNode first = transactionalOperations.executeJson(key, REQUEST_HASH, () -> {
            supplierCalls.incrementAndGet();
            return expected;
        });
        JsonNode replay = transactionalOperations.executeJson(key, REQUEST_HASH, () -> {
            supplierCalls.incrementAndGet();
            return objectMapper.createObjectNode().put("status", "must-not-run");
        });

        assertEquals(expected, first);
        assertEquals(expected, replay);
        assertEquals(1, supplierCalls.get());
    }

    @Test
    void replaysDtoResultsWithoutExecutingSupplierAgain() {
        IdempotencyKey key = keyFor("replay-dto");
        AtomicInteger supplierCalls = new AtomicInteger();
        ResultDto expected = new ResultDto("contract-42", "CREATED");

        ResultDto first = transactionalOperations.execute(key, REQUEST_HASH, ResultDto.class, () -> {
            supplierCalls.incrementAndGet();
            return expected;
        });
        ResultDto replay = transactionalOperations.execute(key, REQUEST_HASH, ResultDto.class, () -> {
            supplierCalls.incrementAndGet();
            return new ResultDto("must-not", "RUN");
        });

        assertEquals(expected, first);
        assertEquals(expected, replay);
        assertEquals(1, supplierCalls.get());
    }

    @Test
    void rejectsIdempotencyCallsOutsideAnActiveTransaction() {
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> idempotencyService.execute(
                        ACTOR,
                        ROUTE,
                        keyFor("outside-transaction"),
                        REQUEST_HASH,
                        String.class,
                        () -> "must-not-run"));

        assertEquals("Idempotent writes require an active transaction", exception.getMessage());
    }

    @Test
    void rollsBackAuditAndIdempotencyRecordWhenBusinessActionFails() {
        IdempotencyKey key = keyFor("failing-transaction");

        assertThrows(IllegalStateException.class, () -> transactionalOperations.executeAndFail(key));

        assertEquals(0, idempotencyRecordCount(key));
        Integer auditEvents = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM audit_event
                WHERE entity_id = 'contract-failure-42'
                """, Integer.class);
        assertEquals(0, auditEvents);
    }

    @Test
    void concurrentRequestsWithTheSameKeyReachMysqlLockWaitAndExecuteOnlyOneBusinessAction() throws Exception {
        IdempotencyKey key = keyFor("concurrent-retry");
        AtomicInteger supplierCalls = new AtomicInteger();
        CountDownLatch firstSupplierStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstSupplier = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<String> first = executor.submit(() -> transactionalOperations.execute(
                    key,
                    REQUEST_HASH,
                    String.class,
                    () -> {
                        supplierCalls.incrementAndGet();
                        firstSupplierStarted.countDown();
                        await(releaseFirstSupplier);
                        return "contract-created";
                    }));
            assertTrue(firstSupplierStarted.await(5, TimeUnit.SECONDS));

            Future<String> second = executor.submit(() -> transactionalOperations.execute(
                    key,
                    REQUEST_HASH,
                    String.class,
                    () -> {
                        supplierCalls.incrementAndGet();
                        return "must-not-run";
                    }));
            awaitIdempotencyLockWait();
            assertFalse(second.isDone());
            releaseFirstSupplier.countDown();

            assertEquals("contract-created", first.get(10, TimeUnit.SECONDS));
            assertEquals("contract-created", second.get(10, TimeUnit.SECONDS));
        }
        assertEquals(1, supplierCalls.get());
    }

    private Integer idempotencyRecordCount(IdempotencyKey key) {
        return jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM idempotency_record
                WHERE actor_id = ? AND route = ? AND idempotency_key = ?
                """, Integer.class, ACTOR.id(), ROUTE.value(), key.value());
    }

    private void awaitIdempotencyLockWait() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            Integer waitingLocks = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*)
                    FROM performance_schema.data_lock_waits waits
                    JOIN performance_schema.data_locks locks
                      ON waits.REQUESTING_ENGINE_LOCK_ID = locks.ENGINE_LOCK_ID
                    WHERE locks.OBJECT_SCHEMA = DATABASE()
                      AND locks.OBJECT_NAME = 'idempotency_record'
                    """, Integer.class);
            if (waitingLocks != null && waitingLocks > 0) {
                return;
            }
            Thread.sleep(25);
        }
        fail("The second request did not reach a MySQL lock wait for idempotency_record");
    }

    private static IdempotencyKey keyFor(String scenario) {
        return new IdempotencyKey("it-" + scenario);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for concurrent transaction");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for concurrent transaction", exception);
        }
    }

    public record ResultDto(String id, String status) {
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TransactionalOperationsConfiguration {

        @Bean
        TransactionalOperations transactionalOperations(
                IdempotencyService idempotencyService,
                AuditWriter auditWriter,
                ObjectMapper objectMapper) {
            return new TransactionalOperations(idempotencyService, auditWriter, objectMapper);
        }
    }

    static class TransactionalOperations {

        private final IdempotencyService idempotencyService;
        private final AuditWriter auditWriter;
        private final ObjectMapper objectMapper;

        TransactionalOperations(
                IdempotencyService idempotencyService,
                AuditWriter auditWriter,
                ObjectMapper objectMapper) {
            this.idempotencyService = idempotencyService;
            this.auditWriter = auditWriter;
            this.objectMapper = objectMapper;
        }

        @Transactional
        public <T> T execute(
                IdempotencyKey key,
                RequestHash requestHash,
                Class<T> resultType,
                Supplier<T> action) {
            return idempotencyService.execute(ACTOR, ROUTE, key, requestHash, resultType, action);
        }

        @Transactional
        public <T> T execute(
                IdempotencyKey key,
                RequestHash requestHash,
                TypeReference<T> resultType,
                Supplier<T> action) {
            return idempotencyService.execute(ACTOR, ROUTE, key, requestHash, resultType, action);
        }

        @Transactional
        public JsonNode executeJson(IdempotencyKey key, RequestHash requestHash, Supplier<JsonNode> action) {
            return idempotencyService.execute(ACTOR, ROUTE, key, requestHash, action);
        }

        @Transactional
        public void executeAndFail(IdempotencyKey key) {
            idempotencyService.execute(
                    ACTOR,
                    ROUTE,
                    key,
                    REQUEST_HASH,
                    String.class,
                    () -> {
                        auditWriter.record(new AuditCommand(
                                "request-failure-42",
                                ACTOR.id(),
                                "contract",
                                "contract-failure-42",
                                "UPDATED",
                                "FAILURE",
                                objectMapper.createObjectNode(),
                                objectMapper.createObjectNode(),
                                objectMapper.createObjectNode(),
                                "c".repeat(64),
                                "d".repeat(64)));
                        throw new IllegalStateException("business action failed");
                    });
        }

        @Transactional
        public void recordAuditEvent() throws Exception {
            JsonNode before = objectMapper.valueToTree(Map.of(
                    "password", "password-value",
                    "profile", Map.of(
                            "api-key", "full-api-key-value",
                            "private_key", "private-key-value")));
            JsonNode after = objectMapper.valueToTree(Map.of(
                    "authorization", "Bearer unsafe-token",
                    "cookie", "session-cookie-value",
                    "sessionId", "session-id-value"));
            JsonNode metadata = objectMapper.valueToTree(Map.of(
                    "csrf", "csrf-value",
                    "nested", Map.of("clientSecret", "nested-secret-value"),
                    "entries", List.of(Map.of(
                            "xsrf", "xsrf-value",
                            "session", "array-session-value"))));

            auditWriter.record(new AuditCommand(
                    "request-42",
                    ACTOR.id(),
                    "contract",
                    "contract-42",
                    "UPDATED",
                    "SUCCESS",
                    before,
                    after,
                    metadata,
                    "c".repeat(64),
                    "d".repeat(64)));
        }
    }
}
