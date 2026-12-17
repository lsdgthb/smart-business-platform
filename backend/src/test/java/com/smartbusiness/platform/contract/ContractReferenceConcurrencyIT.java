package com.smartbusiness.platform.contract;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.sql.DriverManager;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartbusiness.platform.common.audit.WriteFailureAuditService;
import com.smartbusiness.platform.common.audit.WriteFailureAuditor;
import com.smartbusiness.platform.contract.application.BudgetContractReference;
import com.smartbusiness.platform.contract.application.ContractApplicationService;
import com.smartbusiness.platform.contract.application.ContractRootLockProbe;
import com.smartbusiness.platform.iam.UserId;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.MountableFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the HTTP concurrency contract with real MySQL row locks, rather than serial stale-version calls.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ContractReferenceConcurrencyIT.TestProbeConfiguration.class)
@ActiveProfiles("test")
class ContractReferenceConcurrencyIT {

    private static final UUID EDITOR_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final String EDITOR_USERNAME = "concurrency.editor";
    private static final String PASSWORD = "integration-only-password";

    private static final String EXTERNAL_JDBC_URL = System.getenv("CONTRACT_REFERENCE_TEST_JDBC_URL");
    private static final String EXTERNAL_USERNAME = System.getenv("CONTRACT_REFERENCE_TEST_USERNAME");
    private static final String EXTERNAL_PASSWORD = System.getenv("CONTRACT_REFERENCE_TEST_PASSWORD");

    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withUsername("platform_test")
            .withPassword("platform_test_password")
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("grant-performance-schema.sql"),
                    "/docker-entrypoint-initdb.d/10-grant-performance-schema.sql");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        if (EXTERNAL_JDBC_URL != null && !EXTERNAL_JDBC_URL.isBlank()) {
            assertExternalSchemaIsEmpty();
            registry.add("spring.datasource.url", () -> EXTERNAL_JDBC_URL);
            registry.add("spring.datasource.username", () -> EXTERNAL_USERNAME);
            registry.add("spring.datasource.password", () -> EXTERNAL_PASSWORD);
        } else {
            MYSQL.start();
            registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
            registry.add("spring.datasource.username", MYSQL::getUsername);
            registry.add("spring.datasource.password", MYSQL::getPassword);
        }
        registry.add("iam.session.development-allow-insecure-cookie", () -> true);
    }

    @AfterAll
    static void stopContainerFallback() {
        if ((EXTERNAL_JDBC_URL == null || EXTERNAL_JDBC_URL.isBlank()) && MYSQL.isRunning()) {
            MYSQL.stop();
        }
    }

    private static void assertExternalSchemaIsEmpty() {
        try (var connection = DriverManager.getConnection(EXTERNAL_JDBC_URL, EXTERNAL_USERNAME, EXTERNAL_PASSWORD);
             var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()")) {
            result.next();
            if (result.getInt(1) != 0) {
                throw new IllegalStateException("External contract-reference test schema must be empty");
            }
        } catch (java.sql.SQLException exception) {
            throw new IllegalStateException("Cannot verify external contract-reference test schema", exception);
        }
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private BlockingContractRootLockProbe contractRootLockProbe;

    @Autowired
    private TestFailureAuditor failureAuditor;

    @Autowired
    private ContractApplicationService contractApplicationService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @LocalServerPort
    private int port;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM contract_payment_allocation");
        jdbcTemplate.update("DELETE FROM budget_contract_detail");
        jdbcTemplate.update("DELETE FROM budget_monthly_detail");
        jdbcTemplate.update("DELETE FROM budget_project");
        jdbcTemplate.update("DELETE FROM contract_execution_line");
        jdbcTemplate.update("DELETE FROM contract");
        jdbcTemplate.update("DELETE FROM role_permission");
        jdbcTemplate.update("DELETE FROM user_role");
        jdbcTemplate.update("DELETE FROM user_data_scope");
        jdbcTemplate.update("DELETE FROM iam_permission");
        jdbcTemplate.update("DELETE FROM iam_role");
        jdbcTemplate.update("DELETE FROM iam_user");
        jdbcTemplate.update("DELETE FROM audit_event");
        jdbcTemplate.update("DELETE FROM idempotency_record");
        jdbcTemplate.update("""
                INSERT INTO fiscal_year (fiscal_year, status, version, created_at, created_by, updated_at, updated_by)
                VALUES (2025, 'OPEN', 0, UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                ON DUPLICATE KEY UPDATE status = 'OPEN', version = 0, updated_at = UTC_TIMESTAMP(6), updated_by = 'test'
                """);
        jdbcTemplate.update("UPDATE fiscal_year SET status = 'OPEN', version = 0 WHERE fiscal_year = 2026");
        contractRootLockProbe.reset();
        failureAuditor.setFailWrites(false);
        insertUser(EDITOR_ID, EDITOR_USERNAME, Set.of("CONTRACT_VIEW", "CONTRACT_EDIT", "BUDGET_VIEW", "BUDGET_EDIT"));
    }

    @Test
    void concurrentlySavingTheSameRootVersionYieldsOneSuccessAndOneSnapshotConflict() throws Exception {
        SessionCookies editor = editableEditor();
        JsonNode created = createContract(editor, "CONCURRENT-001", "初始合同", null);
        Map<String, Object> first = existingContract(created, "并发甲");
        Map<String, Object> second = existingContract(created, "并发乙");
        contractRootLockProbe.blockAfterFirstLock(UUID.fromString(created.path("id").asText()));

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<JsonNode>> firstResponse = executor.submit(concurrentSave(editor, "same-version-first", first));
            try {
                assertTrue(contractRootLockProbe.awaitFirstLock());

                Future<ResponseEntity<JsonNode>> secondResponse = executor.submit(concurrentSave(editor, "same-version-second", second));
                try {
                    awaitContractRootLockWaitAcrossIndexes(created.path("id").asText(), secondResponse);
                    assertFalse(secondResponse.isDone(),
                            "The second HTTP transaction must still be waiting for the held contract root lock");
                } finally {
                    contractRootLockProbe.releaseFirstLock();
                }

                List<ResponseEntity<JsonNode>> responses = List.of(firstResponse.get(10, TimeUnit.SECONDS), secondResponse.get(10, TimeUnit.SECONDS));
                ResponseEntity<JsonNode> success = responses.stream()
                        .filter(response -> response.getStatusCode().equals(HttpStatus.OK)).findFirst().orElseThrow();
                ResponseEntity<JsonNode> conflict = responses.stream()
                        .filter(response -> response.getStatusCode().equals(HttpStatus.CONFLICT)).findFirst().orElseThrow();
                JsonNode saved = success.getBody().path("items").get(0);

                assertEquals("OPTIMISTIC_LOCK_CONFLICT", conflict.getBody().path("code").asText());
                assertEquals(saved.path("id").asText(), conflict.getBody().path("currentSnapshot").path("id").asText());
                assertEquals(saved.path("version").asText(), conflict.getBody().path("currentSnapshot").path("version").asText());
                assertEquals(saved.path("name").asText(), conflict.getBody().path("currentSnapshot").path("name").asText());
                assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM contract WHERE id = ?", Integer.class,
                        created.path("id").asText()));
            } finally {
                contractRootLockProbe.releaseFirstLock();
            }
        }
    }

    @Test
    void replayUsesTheStoredResultButAReusedKeyWithDifferentBodyIsRejected() {
        SessionCookies editor = editableEditor();
        ResponseEntity<JsonNode> created = batchSave(editor, "idempotent-contract", List.of(contract("IDEMPOTENT-001", "幂等合同", List.of())));
        ResponseEntity<JsonNode> replay = batchSave(editor, "idempotent-contract", List.of(contract("IDEMPOTENT-001", "幂等合同", List.of())));
        ResponseEntity<JsonNode> mismatch = batchSave(editor, "idempotent-contract", List.of(contract("IDEMPOTENT-002", "不同正文", List.of())));

        assertEquals(HttpStatus.OK, created.getStatusCode());
        assertEquals(HttpStatus.OK, replay.getStatusCode());
        assertEquals(created.getBody().path("items").get(0).path("id").asText(), replay.getBody().path("items").get(0).path("id").asText());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM contract", Integer.class));
        assertEquals(HttpStatus.CONFLICT, mismatch.getStatusCode());
        assertEquals("IDEMPOTENCY_KEY_REUSED", mismatch.getBody().path("code").asText());
    }

    @Test
    void blocksDeactivationWhenBudgetAndAllocationReferencesExistAndReturnsTheImpactSummary() {
        SessionCookies editor = editableEditor();
        JsonNode created = createContract(editor, "REFERENCE-001", "被引用合同", "10000");
        String contractId = created.path("id").asText();
        String executionLineId = created.path("executionLines").get(0).path("id").asText();
        ResponseEntity<JsonNode> project = saveProjects(editor, "referencing-project", List.of(project("引用预算", contractId)));
        assertEquals(HttpStatus.OK, project.getStatusCode());
        String detailId = project.getBody().path("items").get(0).path("monthlyDetails").get(0).path("id").asText();
        ResponseEntity<JsonNode> allocation = allocate(editor, "referencing-allocation", detailId, executionLineId, "100");
        assertEquals(HttpStatus.OK, allocation.getStatusCode());

        ResponseEntity<JsonNode> deactivation = batchSave(editor, "blocked-deactivation", List.of(existingContract(created, "被引用合同", false)));

        assertEquals(HttpStatus.CONFLICT, deactivation.getStatusCode());
        assertEquals("CONTRACT_REFERENCED", deactivation.getBody().path("code").asText());
        assertEquals(1, deactivation.getBody().path("impactSummary").path("budgetProjects").asInt());
        assertEquals(1, deactivation.getBody().path("impactSummary").path("paymentAllocations").asInt());
        assertEquals(0, deactivation.getBody().path("impactSummary").path("incidents").asInt());
        assertTrue(jdbcTemplate.queryForObject("SELECT active FROM contract WHERE id = ?", Boolean.class, contractId));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM contract_payment_allocation", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_event WHERE entity_type = 'contract' AND action = 'DEACTIVATED' AND outcome = 'FAILURE'", Integer.class));
    }

    @Test
    void blocksDeactivationWhenAContractIsReferencedByANextYearBudgetDetail() {
        SessionCookies editor = editableEditor();
        JsonNode created = createContract(editor, 2025, "CROSS-YEAR-REFERENCE-001", "跨年被引用合同", null);
        String contractId = created.path("id").asText();
        String projectId = UUID.randomUUID().toString();
        String detailId = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, project_name, primary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents,
                    quarter_two_total_cents, quarter_three_total_cents, quarter_four_total_cents,
                    active, model_version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, '跨年引用预算', 'CAT_1_OPERATIONS', 100, 0, 0, 0, 0,
                    TRUE, 'DETAIL', UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, projectId);
        jdbcTemplate.update("""
                INSERT INTO budget_contract_detail (
                    id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,
                    payment_status_code, payment_amount_cents, active,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 2025, ?, 'PAID', 100, TRUE,
                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, detailId, projectId, contractId);

        ResponseEntity<JsonNode> deactivation = batchSave(editor, 2025, "blocked-cross-year-deactivation",
                List.of(existingContract(created, "跨年被引用合同", false)));

        assertEquals(HttpStatus.CONFLICT, deactivation.getStatusCode());
        assertEquals("CONTRACT_REFERENCED", deactivation.getBody().path("code").asText());
        assertEquals(1, deactivation.getBody().path("impactSummary").path("budgetProjects").asInt());
        assertTrue(jdbcTemplate.queryForObject("SELECT active FROM contract WHERE id = ?", Boolean.class, contractId));
    }

    @Test
    void concurrentCrossYearReferenceCreationAndDeactivationCannotLeaveAnActiveReferenceToAnInactiveContract()
            throws Exception {
        SessionCookies editor = editableEditor();
        JsonNode created = createContract(editor, 2025, "CROSS-YEAR-RACE-001", "跨年并发合同", null);
        UUID contractId = UUID.fromString(created.path("id").asText());
        String projectId = UUID.randomUUID().toString();
        String detailId = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, project_name, primary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents,
                    quarter_two_total_cents, quarter_three_total_cents, quarter_four_total_cents,
                    active, model_version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, '跨年并发预算', 'CAT_1_OPERATIONS', 100, 0, 0, 0, 0,
                    TRUE, 'DETAIL', UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, projectId);
        CountDownLatch referenceLockAcquired = new CountDownLatch(1);
        CountDownLatch allowReferenceInsert = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<BudgetContractReference> reference = executor.submit(() -> {
                IamPrincipal principal = new IamPrincipal(new UserId(EDITOR_ID), EDITOR_USERNAME, EDITOR_USERNAME,
                        "unused", Set.of("ROLE_CONCURRENCY_EDITOR"), Set.of("BUDGET_EDIT"),
                        DataScopeContext.all(), true);
                SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        principal, null, principal.getAuthorities()));
                try {
                    return new TransactionTemplate(transactionManager).execute(status -> {
                        BudgetContractReference locked = contractApplicationService
                                .requireAuthorizedBudgetContract(2025, contractId);
                        referenceLockAcquired.countDown();
                        awaitLatch(allowReferenceInsert);
                        jdbcTemplate.update("""
                                INSERT INTO budget_contract_detail (
                                    id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,
                                    payment_status_code, payment_amount_cents, active,
                                    created_at, created_by, updated_at, updated_by)
                                VALUES (?, 2026, ?, 2025, ?, 'PAID', 100, TRUE,
                                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                                """, detailId, projectId, contractId.toString());
                        return locked;
                    });
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            assertTrue(referenceLockAcquired.await(10, TimeUnit.SECONDS));

            Future<ResponseEntity<JsonNode>> deactivation = executor.submit(() -> new TestRestTemplate().exchange(
                    url("/api/v1/contract-years/2025/sheet/batch-save"), HttpMethod.POST,
                    new HttpEntity<>(Map.of("items", List.of(existingContract(created, "跨年并发合同", false))),
                            withIdempotency(editor, "cross-year-race-deactivation")), JsonNode.class));
            try {
                awaitContractRootLockWaitAcrossIndexes(contractId.toString(), deactivation);
                assertFalse(deactivation.isDone(),
                        "Contract deactivation must wait for the transaction creating the budget reference");
            } finally {
                allowReferenceInsert.countDown();
            }

            BudgetContractReference locked = reference.get(10, TimeUnit.SECONDS);
            ResponseEntity<JsonNode> rejected = deactivation.get(10, TimeUnit.SECONDS);
            assertEquals(2025, locked.contractFiscalYear());
            assertEquals(contractId, locked.contractId());
            assertEquals(HttpStatus.CONFLICT, rejected.getStatusCode());
            assertEquals("CONTRACT_REFERENCED", rejected.getBody().path("code").asText());
            assertEquals(0, jdbcTemplate.queryForObject("""
                    SELECT COUNT(*)
                    FROM budget_contract_detail d
                    JOIN contract c ON c.id = d.contract_id
                    WHERE d.active = TRUE AND c.active = FALSE
                    """, Integer.class));
        } finally {
            allowReferenceInsert.countDown();
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting to continue the cross-year reference transaction");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while coordinating the cross-year reference transaction", exception);
        }
    }

    @Test
    void rejectsMoreThanOneHundredRootsAndMoreThanFiveThousandSubmittedEditableCells() {
        SessionCookies editor = editableEditor();
        List<Map<String, Object>> tooManyRoots = new ArrayList<>();
        for (int index = 0; index < 101; index++) {
            tooManyRoots.add(contract("ROOT-LIMIT-" + index, "根限制 " + index, List.of()));
        }
        ResponseEntity<JsonNode> roots = batchSave(editor, "too-many-roots", tooManyRoots);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, roots.getStatusCode());
        assertEquals("BATCH_MUTATION_LIMIT_EXCEEDED", roots.getBody().path("code").asText());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_event "
                + "WHERE entity_type = 'contract' AND action = 'BATCH_SAVE' AND outcome = 'FAILURE'", Integer.class));

        List<Map<String, Object>> tooManyCells = new ArrayList<>();
        for (int contractIndex = 0; contractIndex < 6; contractIndex++) {
            List<Map<String, Object>> lines = new ArrayList<>();
            for (int lineIndex = 0; lineIndex < 1_000; lineIndex++) {
                lines.add(Map.of("paymentStatus", "UNPAID"));
            }
            tooManyCells.add(contract("CELL-LIMIT-" + contractIndex, "单元格限制 " + contractIndex, lines));
        }
        ResponseEntity<JsonNode> cells = batchSave(editor, "too-many-cells", tooManyCells);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, cells.getStatusCode());
        assertEquals("BATCH_MUTATION_LIMIT_EXCEEDED", cells.getBody().path("code").asText());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM contract WHERE contract_number_normalized LIKE 'CELL-LIMIT-%'", Integer.class));
    }

    @Test
    void countsExplicitNullAndZeroSortOrderAsSubmittedContractCells() {
        SessionCookies editor = editableEditor();
        List<Map<String, Object>> contracts = new ArrayList<>();
        for (int contractIndex = 0; contractIndex < 5; contractIndex++) {
            List<Map<String, Object>> lines = new ArrayList<>();
            for (int lineIndex = 0; lineIndex < 1_000; lineIndex++) {
                Map<String, Object> line = new java.util.LinkedHashMap<>();
                line.put("sortOrder", 0);
                line.put("paymentStatus", "UNPAID");
                line.put("paymentStageCode", null);
                line.put("actualPaymentDate", null);
                line.put("paymentAmountCents", null);
                line.put("taxIncludedAmountCents", null);
                line.put("taxExcludedAmountCents", null);
                line.put("inputTaxAmountCents", null);
                line.put("expectedPaymentDate", null);
                line.put("active", null);
                lines.add(line);
            }
            contracts.add(contract("PRESENCE-" + contractIndex, "字段存在性 " + contractIndex, lines));
        }

        ResponseEntity<JsonNode> response = batchSave(editor, "presence-contract-cells", contracts);

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, response.getStatusCode());
        assertEquals("BATCH_MUTATION_LIMIT_EXCEEDED", response.getBody().path("code").asText());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM contract "
                + "WHERE contract_number_normalized LIKE 'PRESENCE-%'", Integer.class));
    }

    @Test
    void countsExplicitNullAsSubmittedBudgetCells() {
        SessionCookies editor = editableEditor();
        JsonNode contract = createContract(editor, "BUDGET-PRESENCE-001", "预算字段存在性合同", null);
        List<Map<String, Object>> projects = new ArrayList<>();
        for (int projectIndex = 0; projectIndex < 5; projectIndex++) {
            List<Map<String, Object>> details = new ArrayList<>();
            for (int detailIndex = 0; detailIndex < 1_000; detailIndex++) {
                Map<String, Object> detail = new java.util.LinkedHashMap<>();
                detail.put("monthCode", "MONTH_01");
                detail.put("contractId", contract.path("id").asText());
                detail.put("plannedAmountCents", null);
                detail.put("active", null);
                details.add(detail);
            }
            Map<String, Object> project = new java.util.LinkedHashMap<>();
            project.put("projectName", "预算字段存在性 " + projectIndex);
            project.put("primaryCategoryCode", "CAT_1_OPERATIONS");
            project.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
            project.put("annualExpectedExpenditureCents", "100");
            project.put("quarterOneTotalCents", "0");
            project.put("quarterTwoTotalCents", "0");
            project.put("quarterThreeTotalCents", "0");
            project.put("quarterFourTotalCents", "0");
            project.put("monthlyDetails", details);
            projects.add(project);
        }

        ResponseEntity<JsonNode> response = saveProjects(editor, "presence-budget-cells", projects);

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, response.getStatusCode());
        assertEquals("BATCH_MUTATION_LIMIT_EXCEEDED", response.getBody().path("code").asText());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_project "
                + "WHERE project_name LIKE '预算字段存在性 %'", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_event "
                + "WHERE entity_type = 'budget_project' AND action = 'BATCH_SAVE' AND outcome = 'FAILURE'", Integer.class));
    }

    @Test
    void preservesContractConflictAndLimitResponsesWhenFailureAuditThrows() {
        SessionCookies editor = editableEditor();
        JsonNode created = createContract(editor, "AUDIT-FAIL-001", "审计失败合同", null);
        ResponseEntity<JsonNode> updated = batchSave(editor, "audit-fail-winner", List.of(existingContract(created, "获胜更新")));
        assertEquals(HttpStatus.OK, updated.getStatusCode());

        failureAuditor.setFailWrites(true);
        ResponseEntity<JsonNode> conflict = batchSave(editor, "audit-fail-stale", List.of(existingContract(created, "陈旧更新")));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        assertEquals("OPTIMISTIC_LOCK_CONFLICT", conflict.getBody().path("code").asText());

        List<Map<String, Object>> tooManyRoots = new ArrayList<>();
        for (int index = 0; index < 101; index++) {
            tooManyRoots.add(contract("AUDIT-LIMIT-" + index, "审计限制 " + index, List.of()));
        }
        ResponseEntity<JsonNode> limit = batchSave(editor, "audit-fail-limit", tooManyRoots);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, limit.getStatusCode());
        assertEquals("BATCH_MUTATION_LIMIT_EXCEEDED", limit.getBody().path("code").asText());

        List<Map<String, Object>> tooManyProjects = new ArrayList<>();
        for (int index = 0; index < 101; index++) {
            tooManyProjects.add(Map.of("projectName", "审计预算限制 " + index,
                    "primaryCategoryCode", "CAT_1_OPERATIONS", "annualExpectedExpenditureCents", "100"));
        }
        ResponseEntity<JsonNode> budgetLimit = saveProjects(editor, "audit-fail-budget-limit", tooManyProjects);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, budgetLimit.getStatusCode());
        assertEquals("BATCH_MUTATION_LIMIT_EXCEEDED", budgetLimit.getBody().path("code").asText());
    }

    @Test
    void preservesReferencedResponseWhenFailureAuditThrows() {
        SessionCookies editor = editableEditor();
        JsonNode created = createContract(editor, "AUDIT-REFERENCE-001", "审计引用合同", "10000");
        String contractId = created.path("id").asText();
        String executionLineId = created.path("executionLines").get(0).path("id").asText();
        ResponseEntity<JsonNode> project = saveProjects(editor, "audit-reference-project", List.of(project("审计引用预算", contractId)));
        assertEquals(HttpStatus.OK, project.getStatusCode());
        String detailId = project.getBody().path("items").get(0).path("monthlyDetails").get(0).path("id").asText();
        assertEquals(HttpStatus.OK, allocate(editor, "audit-reference-allocation", detailId, executionLineId, "100").getStatusCode());

        failureAuditor.setFailWrites(true);
        ResponseEntity<JsonNode> response = batchSave(editor, "audit-reference-deactivation",
                List.of(existingContract(created, "审计引用合同", false)));

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals("CONTRACT_REFERENCED", response.getBody().path("code").asText());
    }

    private void awaitContractRootLockWaitAcrossIndexes(String contractId, Future<?> waitingRequest)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        String lockDataPattern = "%" + contractId + "%";
        while (System.nanoTime() < deadline) {
            if (waitingRequest.isDone()) {
                throw new AssertionError("The HTTP request completed before reaching the expected contract root lock wait");
            }
            Integer matchingWaits = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*)
                    FROM performance_schema.data_lock_waits waits
                    JOIN performance_schema.data_locks requesting
                      ON waits.REQUESTING_ENGINE_LOCK_ID = requesting.ENGINE_LOCK_ID
                    JOIN performance_schema.data_locks blocking
                      ON waits.BLOCKING_ENGINE_LOCK_ID = blocking.ENGINE_LOCK_ID
                    WHERE requesting.ENGINE_TRANSACTION_ID <> blocking.ENGINE_TRANSACTION_ID
                      AND requesting.OBJECT_SCHEMA = DATABASE()
                      AND requesting.OBJECT_NAME = 'contract'
                      AND blocking.OBJECT_SCHEMA = DATABASE()
                      AND blocking.OBJECT_NAME = 'contract'
                      AND (requesting.LOCK_DATA LIKE ? OR blocking.LOCK_DATA LIKE ?)
                    """, Integer.class, lockDataPattern, lockDataPattern);
            if (matchingWaits != null && matchingWaits > 0) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("The HTTP request did not wait on the referenced contract across its lock indexes");
    }

    private Callable<ResponseEntity<JsonNode>> concurrentSave(
            SessionCookies session,
            String idempotencyKey,
            Map<String, Object> item) {
        return () -> new TestRestTemplate().exchange(url("/api/v1/contract-years/2026/sheet/batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(item)), withIdempotency(session, idempotencyKey)), JsonNode.class);
    }

    private JsonNode createContract(SessionCookies session, String number, String name, String paidCents) {
        return createContract(session, 2026, number, name, paidCents);
    }

    private JsonNode createContract(SessionCookies session, int year, String number, String name, String paidCents) {
        List<Map<String, Object>> executionLines = paidCents == null ? List.of() : List.of(Map.of(
                "paymentStatus", "PAID", "actualPaymentDate", year + "-01-10", "paymentAmountCents", paidCents));
        ResponseEntity<JsonNode> response = batchSave(session, year, "create-" + number,
                List.of(contract(number, name, executionLines)));
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody().path("items").get(0);
    }

    private Map<String, Object> existingContract(JsonNode stored, String name) {
        return existingContract(stored, name, stored.path("active").asBoolean());
    }

    private Map<String, Object> existingContract(JsonNode stored, String name, boolean active) {
        Map<String, Object> item = new java.util.LinkedHashMap<>();
        item.put("id", stored.path("id").asText());
        item.put("version", stored.path("version").asText());
        item.put("contractNumber", stored.path("contractNumber").asText());
        item.put("name", name);
        item.put("active", active);
        item.put("executionLines", List.of());
        return item;
    }

    private Map<String, Object> contract(String number, String name, List<Map<String, Object>> executionLines) {
        return new java.util.LinkedHashMap<>(Map.of("contractNumber", number, "name", name, "active", true,
                "executionLines", executionLines));
    }

    private Map<String, Object> project(String name, String contractId) {
        return new java.util.LinkedHashMap<>(Map.of(
                "projectName", name,
                "primaryCategoryCode", "CAT_1_OPERATIONS",
                "secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS",
                "annualExpectedExpenditureCents", "100",
                "quarterOneTotalCents", "0",
                "quarterTwoTotalCents", "0",
                "quarterThreeTotalCents", "0",
                "quarterFourTotalCents", "0",
                "monthlyDetails", List.of(Map.of("monthCode", "MONTH_01", "contractId", contractId, "plannedAmountCents", "100"))));
    }

    private ResponseEntity<JsonNode> batchSave(SessionCookies session, String idempotencyKey, List<Map<String, Object>> items) {
        return batchSave(session, 2026, idempotencyKey, items);
    }

    private ResponseEntity<JsonNode> batchSave(
            SessionCookies session,
            int year,
            String idempotencyKey,
            List<Map<String, Object>> items) {
        return rest.exchange(url("/api/v1/contract-years/" + year + "/sheet/batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", items), withIdempotency(session, idempotencyKey)), JsonNode.class);
    }

    private ResponseEntity<JsonNode> saveProjects(SessionCookies session, String idempotencyKey, List<Map<String, Object>> projects) {
        return rest.exchange(url("/api/v1/budget-years/2026/projects/batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", projects), withIdempotency(session, idempotencyKey)), JsonNode.class);
    }

    private ResponseEntity<JsonNode> allocate(SessionCookies session, String idempotencyKey, String detailId, String lineId, String cents) {
        return rest.exchange(url("/api/v1/budget-years/2026/payment-allocations"), HttpMethod.POST,
                new HttpEntity<>(Map.of("monthlyDetailId", detailId, "executionLineId", lineId, "allocationAmountCents", cents),
                        withIdempotency(session, idempotencyKey)), JsonNode.class);
    }

    private SessionCookies editableEditor() {
        SessionCookies session = login(EDITOR_USERNAME);
        ResponseEntity<JsonNode> grant = rest.exchange(url("/api/v1/auth/edit-grant"), HttpMethod.POST,
                new HttpEntity<>(Map.of("password", PASSWORD), session.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, grant.getStatusCode());
        return session;
    }

    private SessionCookies login(String username) {
        SessionCookies csrf = csrf();
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/auth/login"), HttpMethod.POST,
                new HttpEntity<>(Map.of("username", username, "password", PASSWORD), csrf.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return csrf.withSession(cookie(response.getHeaders(), "SESSION"));
    }

    private SessionCookies csrf() {
        ResponseEntity<JsonNode> response = rest.getForEntity(url("/api/v1/auth/csrf"), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return new SessionCookies(cookie(response.getHeaders(), "XSRF-TOKEN"), null,
                response.getBody().path("token").asText(), response.getBody().path("headerName").asText());
    }

    private HttpHeaders withIdempotency(SessionCookies session, String key) {
        HttpHeaders headers = session.headers();
        headers.set("Idempotency-Key", key);
        return headers;
    }

    private void insertUser(UUID userId, String username, Set<String> permissions) {
        jdbcTemplate.update("""
                INSERT INTO iam_user (id, username, display_name, password_hash, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, userId.toString(), username, username, passwordEncoder.encode(PASSWORD));
        String roleId = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
                VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, roleId, "ROLE_" + username.toUpperCase().replace('.', '_'), username + " role");
        jdbcTemplate.update("INSERT INTO user_role (user_id, role_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))", userId.toString(), roleId);
        jdbcTemplate.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'ALL', NULL, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), userId.toString());
        for (String permission : permissions) {
            String permissionId = UUID.randomUUID().toString();
            jdbcTemplate.update("""
                    INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
                    VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                    """, permissionId, permission, permission);
            jdbcTemplate.update("INSERT INTO role_permission (role_id, permission_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
                    roleId, permissionId);
        }
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private static String cookie(HttpHeaders headers, String name) {
        List<String> values = headers.get(HttpHeaders.SET_COOKIE);
        assertNotNull(values);
        return values.stream().filter(value -> value.startsWith(name + "=")).findFirst()
                .map(value -> value.substring(0, value.indexOf(';')))
                .orElseThrow(() -> new AssertionError("Missing cookie " + name));
    }

    record SessionCookies(String csrfCookie, String sessionCookie, String csrfToken, String csrfHeaderName) {
        HttpHeaders headers() {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("Cookie", csrfCookie + (sessionCookie == null ? "" : "; " + sessionCookie));
            headers.set(csrfHeaderName, csrfToken);
            return headers;
        }

        SessionCookies withSession(String session) {
            return new SessionCookies(csrfCookie, session, csrfToken, csrfHeaderName);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestProbeConfiguration {

        @Bean
        @Primary
        BlockingContractRootLockProbe contractRootLockProbe() {
            return new BlockingContractRootLockProbe();
        }

        @Bean
        @Primary
        TestFailureAuditor testFailureAuditor(WriteFailureAuditService delegate) {
            return new TestFailureAuditor(delegate);
        }
    }

    static final class BlockingContractRootLockProbe implements ContractRootLockProbe {
        private volatile UUID targetId;
        private volatile CountDownLatch firstLocked = new CountDownLatch(1);
        private volatile CountDownLatch releaseFirstLock = new CountDownLatch(1);
        private final AtomicInteger acquiredLocks = new AtomicInteger();

        void blockAfterFirstLock(UUID contractId) {
            targetId = contractId;
        }

        void reset() {
            targetId = null;
            firstLocked = new CountDownLatch(1);
            releaseFirstLock = new CountDownLatch(1);
            acquiredLocks.set(0);
        }

        boolean awaitFirstLock() throws InterruptedException {
            return firstLocked.await(10, TimeUnit.SECONDS);
        }

        void releaseFirstLock() {
            releaseFirstLock.countDown();
        }

        @Override
        public void beforeRootLockAttempt(UUID contractId) {
        }

        @Override
        public void afterRootLockAcquired(UUID contractId) {
            if (contractId.equals(targetId) && acquiredLocks.incrementAndGet() == 1) {
                firstLocked.countDown();
                try {
                    if (!releaseFirstLock.await(10, TimeUnit.SECONDS)) {
                        throw new AssertionError("The test did not release the transaction holding the contract root lock");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while holding the contract root lock", exception);
                }
            }
        }
    }

    static final class TestFailureAuditor implements WriteFailureAuditor {
        private final WriteFailureAuditService delegate;
        private final AtomicBoolean failWrites = new AtomicBoolean();

        TestFailureAuditor(WriteFailureAuditService delegate) {
            this.delegate = delegate;
        }

        void setFailWrites(boolean fail) {
            failWrites.set(fail);
        }

        @Override
        public void record(
                String requestId,
                String actorId,
                String entityType,
                String entityId,
                String action,
                String errorCode,
                String requestHash) {
            if (failWrites.get()) {
                throw new IllegalStateException("test failure audit unavailable");
            }
            delegate.record(requestId, actorId, entityType, entityId, action, errorCode, requestHash);
        }
    }
}
