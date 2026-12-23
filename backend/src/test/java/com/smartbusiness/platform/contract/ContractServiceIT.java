package com.smartbusiness.platform.contract;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.contract.application.ContractApplicationService;
import com.smartbusiness.platform.contract.application.ContractBatchSaveCommand;
import com.smartbusiness.platform.contract.application.ContractExecutionLineCommand;
import com.smartbusiness.platform.contract.application.ContractUpsertCommand;
import com.smartbusiness.platform.contract.domain.ContractNumber;
import com.smartbusiness.platform.contract.domain.PaymentStatus;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import com.smartbusiness.platform.iam.authorization.DataScopeResource;
import com.smartbusiness.platform.year.FiscalYearService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract rules are exercised through real MySQL, Flyway, authentication, CSRF, edit-grant,
 * idempotency, and audit boundaries. Direct HTTP calls must not bypass any write guard.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class ContractServiceIT {

    private static final UUID EDITOR_ID = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID READER_ID = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final String EDITOR_USERNAME = "contract.editor";
    private static final String READER_USERNAME = "contract.reader";
    private static final String PASSWORD = "integration-only-password";
    private static final String FIRST_DEPARTMENT_ID = "d1800000-0000-4000-8000-000000000001";
    private static final String LAST_DEPARTMENT_ID = "d1800000-0000-4000-8000-000000000050";

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withUsername("platform_test")
            .withPassword("platform_test_password");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("iam.session.development-allow-insecure-cookie", () -> true);
    }

    @Autowired
    private ContractApplicationService contractApplicationService;

    @Autowired
    private FiscalYearService fiscalYearService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TestRestTemplate rest;

    @LocalServerPort
    private int port;

    @BeforeEach
    void setUp() {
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
        jdbcTemplate.update("UPDATE fiscal_year SET status = 'OPEN', version = 0 WHERE fiscal_year = 2026");
        insertUser(EDITOR_ID, EDITOR_USERNAME, Set.of("CONTRACT_VIEW", "CONTRACT_EDIT"));
        insertUser(READER_ID, READER_USERNAME, Set.of("CONTRACT_VIEW"));
    }

    @Test
    void normalizesContractNumbersGloballyAndPreservesTheOriginalValue() {
        assertEquals("CN-2026-001", ContractNumber.normalize("  cn-2026-001  "));

        SessionCookies editor = login(EDITOR_USERNAME);
        grantEditAuthorization(editor);
        ResponseEntity<JsonNode> created = batchSave(editor, "number-one", List.of(contract("  cn-2026-001  ", "网络服务")));
        assertEquals(HttpStatus.OK, created.getStatusCode());
        assertEquals("  cn-2026-001  ", created.getBody().path("items").get(0).path("contractNumber").asText());

        ResponseEntity<JsonNode> duplicate = batchSave(editor, "number-two", List.of(contract("CN-2026-001", "重复编号")));
        assertEquals(HttpStatus.CONFLICT, duplicate.getStatusCode());
        assertEquals("CONTRACT_NUMBER_EXISTS", duplicate.getBody().path("code").asText());
    }

    @Test
    void listsTheFixedContractDepartmentOptionsForContractViewers() {
        SessionCookies reader = login(READER_USERNAME);

        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/contracts/department-options"), HttpMethod.GET,
                new HttpEntity<>(reader.headers()), JsonNode.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(50, response.getBody().size());
        assertEquals(FIRST_DEPARTMENT_ID, response.getBody().get(0).path("id").asText());
        assertEquals("国开行", response.getBody().get(0).path("label").asText());
        assertEquals(LAST_DEPARTMENT_ID, response.getBody().get(49).path("id").asText());
        assertEquals("集团公司", response.getBody().get(49).path("label").asText());
    }

    @Test
    void rejectsUnknownContractDepartmentIdsAndAcceptsSeededOptions() {
        SessionCookies editor = login(EDITOR_USERNAME);
        grantEditAuthorization(editor);
        Map<String, Object> unknown = contract("CN-DEPARTMENT-UNKNOWN", "未知部门合同");
        unknown.put("details", Map.of("requestDepartmentId", UUID.randomUUID().toString()));

        ResponseEntity<JsonNode> rejected = clauseBatchSave(editor, 2026, "unknown-department", List.of(unknown));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, rejected.getStatusCode());
        assertEquals("CONTRACT_DEPARTMENT_UNAVAILABLE", rejected.getBody().path("code").asText());

        Map<String, Object> valid = contract("CN-DEPARTMENT-VALID", "有效部门合同");
        valid.put("details", Map.of(
                "requestDepartmentId", FIRST_DEPARTMENT_ID,
                "costDepartmentId", LAST_DEPARTMENT_ID));
        ResponseEntity<JsonNode> accepted = clauseBatchSave(editor, 2026, "valid-department", List.of(valid));

        assertEquals(HttpStatus.OK, accepted.getStatusCode());
        assertEquals(FIRST_DEPARTMENT_ID, accepted.getBody().path("items").get(0)
                .path("details").path("requestDepartmentId").asText());
        assertEquals(LAST_DEPARTMENT_ID, accepted.getBody().path("items").get(0)
                .path("details").path("costDepartmentId").asText());
    }

    @Test
    void rejectsNameMissingAndChangingAnExistingNumber() {
        SessionCookies editor = login(EDITOR_USERNAME);
        grantEditAuthorization(editor);

        ResponseEntity<JsonNode> missingName = batchSave(editor, "missing-name", List.of(contract("CN-2026-002", "  ")));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, missingName.getStatusCode());

        ResponseEntity<JsonNode> created = batchSave(editor, "original-number", List.of(contract("CN-2026-003", "合同名称")));
        JsonNode saved = created.getBody().path("items").get(0);
        ResponseEntity<JsonNode> changedNumber = batchSave(editor, "changed-number", List.of(Map.of(
                "id", saved.path("id").asText(), "version", saved.path("version").asText(),
                "contractNumber", "CN-2026-004", "name", "合同名称", "executionLines", List.of())));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, changedNumber.getStatusCode());
        assertEquals("CONTRACT_NUMBER_IMMUTABLE", changedNumber.getBody().path("code").asText());
    }

    @Test
    void acceptsAnyNumberOfExecutionLinesAndMakesPaidFactsTheirOnlySource() {
        SessionCookies editor = login(EDITOR_USERNAME);
        grantEditAuthorization(editor);
        Map<String, Object> withLines = contract("CN-2026-005", "多履约行合同");
        withLines.put("executionLines", List.of(
                executionLine("PAID", "2026-01-10", "10000", "10000", "9000", "1000"),
                executionLine("UNPAID", null, null, null, null, null),
                executionLine("PAID", "2026-03-10", "20000", "20000", "18000", "2000"),
                executionLine("UNPAID", null, null, null, null, null)));

        ResponseEntity<JsonNode> response = batchSave(editor, "many-lines", List.of(withLines));

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(response.getBody().path("items").get(0).path("version").isTextual());
        assertEquals(4, response.getBody().path("items").get(0).path("executionLines").size());
        assertTrue(response.getBody().path("items").get(0).path("executionLines").get(0).path("version").isTextual());
        assertEquals("PAID", response.getBody().path("items").get(0).path("executionLines").get(0).path("paymentStatus").asText());
    }

    @Test
    void createsAContractWithMultiplePaymentClausesThroughTheClauseLedger() {
        jdbcTemplate.update("""
                INSERT INTO fiscal_year (fiscal_year, status, version, created_at, created_by, updated_at, updated_by)
                VALUES (2028, 'OPEN', 0, UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """);
        SessionCookies editor = login(EDITOR_USERNAME);
        grantEditAuthorization(editor);
        Map<String, Object> contract = contract("CN-2026-CLAUSES", "多期支付条款合同");
        contract.put("totalAmountCents", "600000");
        contract.put("executionLines", List.of(
                clauseLine(997, "第三期：最终验收后支付", "300000", null, null, null),
                clauseLine(998, "第二期：阶段验收后支付", "200000", null, null, null),
                clauseLine(999, "第一期：合同签订后支付", "100000", "PAID", "2029-01-15",
                        Map.of("taxIncludedAmountCents", "100000", "taxExcludedAmountCents", "90000"))));

        ResponseEntity<JsonNode> response = clauseBatchSave(editor, 2028, "create-payment-clauses", List.of(contract));

        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode saved = response.getBody().path("items").get(0);
        assertEquals(3, saved.path("executionLines").size());
        assertEquals(List.of(300_000L, 200_000L, 100_000L), jdbcTemplate.queryForList(
                "SELECT payable_amount_cents FROM contract_execution_line WHERE contract_id = ? ORDER BY sort_order",
                Long.class, saved.path("id").asText()));
    }

    @Test
    void detectsStaleExecutionLineVersionsAndRetiresOnlyExplicitUnpaidLines() {
        SessionCookies editor = login(EDITOR_USERNAME);
        grantEditAuthorization(editor);
        Map<String, Object> initial = contract("CN-2026-005A", "履约行锁合同");
        initial.put("executionLines", List.of(
                executionLine("PAID", "2026-01-10", "10000", "10000", "9000", "1000"),
                executionLine("UNPAID", null, null, null, null, null)));
        ResponseEntity<JsonNode> created = batchSave(editor, "line-lock-create", List.of(initial));
        assertEquals(HttpStatus.OK, created.getStatusCode());

        JsonNode original = created.getBody().path("items").get(0);
        JsonNode originalPaid = original.path("executionLines").get(0);
        JsonNode originalUnpaid = original.path("executionLines").get(1);
        Map<String, Object> firstUpdate = existingContract(original);
        firstUpdate.put("executionLines", List.of(
                existingExecutionLine(originalPaid, "PAID", "2026-01-11", "11000", true),
                existingExecutionLine(originalUnpaid, "UNPAID", null, null, true)));
        ResponseEntity<JsonNode> firstSaved = batchSave(editor, "line-lock-first", List.of(firstUpdate));
        assertEquals(HttpStatus.OK, firstSaved.getStatusCode());

        JsonNode current = firstSaved.getBody().path("items").get(0);
        JsonNode currentPaid = current.path("executionLines").get(0);
        JsonNode currentUnpaid = current.path("executionLines").get(1);
        Map<String, Object> staleLineUpdate = existingContract(current);
        Map<String, Object> stalePaid = existingExecutionLine(currentPaid, "PAID", "2026-02-01", "12000", true);
        stalePaid.put("version", originalPaid.path("version").asText());
        staleLineUpdate.put("executionLines", List.of(
                stalePaid,
                existingExecutionLine(currentUnpaid, "UNPAID", null, null, true)));
        ResponseEntity<JsonNode> stale = batchSave(editor, "line-lock-stale", List.of(staleLineUpdate));
        assertEquals(HttpStatus.CONFLICT, stale.getStatusCode());
        assertEquals("OPTIMISTIC_LOCK_CONFLICT", stale.getBody().path("code").asText());
        assertEquals(11_000L, jdbcTemplate.queryForObject(
                "SELECT payment_amount_cents FROM contract_execution_line WHERE id = ?", Long.class,
                currentPaid.path("id").asText()));

        Map<String, Object> paidRetirement = existingContract(current);
        paidRetirement.put("executionLines", List.of(
                existingExecutionLine(currentPaid, "PAID", "2026-01-11", "11000", false),
                existingExecutionLine(currentUnpaid, "UNPAID", null, null, true)));
        ResponseEntity<JsonNode> paidRejected = batchSave(editor, "line-retire-paid", List.of(paidRetirement));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, paidRejected.getStatusCode());
        assertEquals("PAID_EXECUTION_LINE_RETIRE_FORBIDDEN", paidRejected.getBody().path("code").asText());

        Map<String, Object> staleRetirement = existingContract(current);
        Map<String, Object> staleUnpaidRetirement = existingExecutionLine(currentUnpaid, "UNPAID", null, null, false);
        staleUnpaidRetirement.put("version", originalUnpaid.path("version").asText());
        staleRetirement.put("executionLines", List.of(staleUnpaidRetirement));
        ResponseEntity<JsonNode> staleRetired = batchSave(editor, "line-retire-stale", List.of(staleRetirement));
        assertEquals(HttpStatus.CONFLICT, staleRetired.getStatusCode());
        assertEquals("OPTIMISTIC_LOCK_CONFLICT", staleRetired.getBody().path("code").asText());
        assertTrue(jdbcTemplate.queryForObject(
                "SELECT active FROM contract_execution_line WHERE id = ?", Boolean.class,
                currentUnpaid.path("id").asText()));

        Map<String, Object> retireUnpaid = existingContract(current);
        retireUnpaid.put("executionLines", List.of(
                existingExecutionLine(currentUnpaid, "UNPAID", null, null, false)));
        ResponseEntity<JsonNode> retired = batchSave(editor, "line-retire-unpaid", List.of(retireUnpaid));
        assertEquals(HttpStatus.OK, retired.getStatusCode());
        assertEquals(1, retired.getBody().path("items").get(0).path("executionLines").size());
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM contract_execution_line WHERE contract_id = ?", Integer.class,
                current.path("id").asText()));
        assertFalse(jdbcTemplate.queryForObject(
                "SELECT active FROM contract_execution_line WHERE id = ?", Boolean.class,
                currentUnpaid.path("id").asText()));
        assertEquals(11_000L, jdbcTemplate.queryForObject(
                "SELECT payment_amount_cents FROM contract_execution_line WHERE id = ?", Long.class,
                currentPaid.path("id").asText()));
    }

    @Test
    void rejectsInvalidPaymentStatusPaidLinesWithoutFactsAndTaxMismatches() {
        assertThrows(IllegalArgumentException.class, () -> new ContractExecutionLineCommand(
                UUID.randomUUID(), null, 0, PaymentStatus.UNPAID.name(), null, null, (String) null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new ContractExecutionLineCommand(
                null, null, 0, "NOT_A_STATUS", null, null, (String) null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new ContractExecutionLineCommand(
                null, null, 0, PaymentStatus.PAID.name(), null, null, (String) null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new ContractExecutionLineCommand(
                null, null, 0, PaymentStatus.UNPAID.name(), null, LocalDate.of(2026, 1, 1),
                (String) null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new ContractExecutionLineCommand(
                null, null, 0, PaymentStatus.PAID.name(), null, LocalDate.of(2026, 1, 1),
                "100", "100", "90", "9", null));
        assertThrows(IllegalArgumentException.class, () -> new ContractExecutionLineCommand(
                null, null, 0, PaymentStatus.PAID.name(), null, LocalDate.of(2026, 1, 1), "1",
                "9223372036854775807", "9223372036854775807", "1", null));
    }

    @Test
    void appliesAuthenticationPermissionEditGrantAndClosedYearGuardsToDirectWrites() {
        SessionCookies reader = login(READER_USERNAME);
        ResponseEntity<JsonNode> noPermission = batchSave(reader, "reader-write", List.of(contract("CN-2026-006", "越权写入")));
        assertEquals(HttpStatus.FORBIDDEN, noPermission.getStatusCode());
        assertEquals("FORBIDDEN", noPermission.getBody().path("code").asText());

        SessionCookies editor = login(EDITOR_USERNAME);
        ResponseEntity<JsonNode> withoutGrant = batchSave(editor, "without-grant", List.of(contract("CN-2026-007", "无编辑授权")));
        assertEquals(HttpStatus.FORBIDDEN, withoutGrant.getStatusCode());
        assertEquals("EDIT_GRANT_REQUIRED", withoutGrant.getBody().path("code").asText());

        grantEditAuthorization(editor);
        jdbcTemplate.update("UPDATE fiscal_year SET status = 'CLOSED' WHERE fiscal_year = 2026");
        ResponseEntity<JsonNode> closed = batchSave(editor, "closed-year", List.of(contract("CN-2026-008", "已关闭年度")));
        assertEquals(HttpStatus.CONFLICT, closed.getStatusCode());
        assertEquals("FISCAL_YEAR_NOT_WRITABLE", closed.getBody().path("code").asText());
    }

    @Test
    void requiresWriteScopeForTheSubmittedContractResource() {
        UUID departmentId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        jdbcTemplate.update("DELETE FROM user_data_scope WHERE user_id = ?", EDITOR_ID.toString());
        jdbcTemplate.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), EDITOR_ID.toString(), departmentId.toString());

        SessionCookies editor = login(EDITOR_USERNAME);
        grantEditAuthorization(editor);
        ResponseEntity<JsonNode> outOfScope = batchSave(editor, "scope-denied", List.of(contract("CN-2026-008A", "无范围合同")));
        assertEquals(HttpStatus.FORBIDDEN, outOfScope.getStatusCode());

        Map<String, Object> inScope = contract("CN-2026-008B", "有范围合同");
        inScope.put("departmentId", departmentId.toString());
        ResponseEntity<JsonNode> allowed = batchSave(editor, "scope-allowed", List.of(inScope));
        assertEquals(HttpStatus.OK, allowed.getStatusCode());
    }

    @Test
    void makesBatchWritesAtomicIdempotentAndReturnsSafeDeactivationImpactCounts() {
        SessionCookies editor = login(EDITOR_USERNAME);
        grantEditAuthorization(editor);
        ResponseEntity<JsonNode> created = batchSave(editor, "retryable-create", List.of(contract("CN-2026-009", "幂等合同")));
        assertEquals(HttpStatus.OK, created.getStatusCode());
        ResponseEntity<JsonNode> replay = batchSave(editor, "retryable-create", List.of(contract("CN-2026-009", "幂等合同")));
        assertEquals(HttpStatus.OK, replay.getStatusCode());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM contract WHERE contract_number_normalized = 'CN-2026-009'", Integer.class));

        JsonNode saved = created.getBody().path("items").get(0);
        ResponseEntity<JsonNode> deactivated = batchSave(editor, "deactivate", List.of(Map.of(
                "id", saved.path("id").asText(), "version", saved.path("version").asText(),
                "contractNumber", "CN-2026-009", "name", "幂等合同", "active", false, "executionLines", List.of())));
        assertEquals(HttpStatus.OK, deactivated.getStatusCode());
        assertEquals(0, deactivated.getBody().path("items").get(0).path("referenceCounts").path("budgetProjects").asInt());
        assertFalse(deactivated.getBody().path("items").get(0).path("active").asBoolean());
    }

    @Test
    void rejectsUnregisteredFiltersAndPaginatesOnlyAtTheContractBoundary() {
        SessionCookies editor = login(EDITOR_USERNAME);
        grantEditAuthorization(editor);
        assertEquals(HttpStatus.OK, batchSave(editor, "query-a", List.of(contract("CN-2026-010", "查询合同"))).getStatusCode());
        assertEquals(HttpStatus.OK, batchSave(editor, "query-b", List.of(contract("CN-2026-011", "查询合同"))).getStatusCode());

        ResponseEntity<JsonNode> invalidFilter = rest.exchange(url("/api/v1/contract-years/2026/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 1, "filters", List.of(Map.of("field", "arbitrary_sql", "operator", "EQ", "value", "x"))), editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, invalidFilter.getStatusCode());

        Map<String, Object> nullFilterValue = new java.util.LinkedHashMap<>();
        nullFilterValue.put("field", "name");
        nullFilterValue.put("operator", "EQ");
        nullFilterValue.put("value", null);
        ResponseEntity<JsonNode> nullValue = rest.exchange(url("/api/v1/contract-years/2026/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 1, "filters", List.of(nullFilterValue)), editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, nullValue.getStatusCode());

        ResponseEntity<JsonNode> multipleEqValues = rest.exchange(url("/api/v1/contract-years/2026/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 1, "filters", List.of(Map.of(
                        "field", "name", "operator", "EQ", "value", List.of("查询 A", "查询 B")))), editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, multipleEqValues.getStatusCode());
        assertEquals("CONTRACT_QUERY_NOT_ALLOWED", multipleEqValues.getBody().path("code").asText());

        ResponseEntity<JsonNode> multipleContainsValues = rest.exchange(url("/api/v1/contract-years/2026/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 1, "filters", List.of(Map.of(
                        "field", "name", "operator", "CONTAINS", "value", List.of("查询", "合同")))), editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, multipleContainsValues.getStatusCode());
        assertEquals("CONTRACT_QUERY_NOT_ALLOWED", multipleContainsValues.getBody().path("code").asText());

        ResponseEntity<JsonNode> emptyContainsValues = rest.exchange(url("/api/v1/contract-years/2026/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 1, "filters", List.of(Map.of(
                        "field", "name", "operator", "CONTAINS", "value", List.of()))), editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, emptyContainsValues.getStatusCode());
        assertEquals("CONTRACT_QUERY_NOT_ALLOWED", emptyContainsValues.getBody().path("code").asText());

        ResponseEntity<JsonNode> oversizedCursor = rest.exchange(url("/api/v1/contract-years/2026/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 1, "cursor", "x".repeat(2049)), editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, oversizedCursor.getStatusCode());
        assertEquals("CONTRACT_QUERY_NOT_ALLOWED", oversizedCursor.getBody().path("code").asText());

        ResponseEntity<JsonNode> firstPage = rest.exchange(url("/api/v1/contract-years/2026/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 1), editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, firstPage.getStatusCode());
        assertEquals(1, firstPage.getBody().path("items").size());
        assertTrue(firstPage.getBody().path("page").path("hasNext").asBoolean());

        ResponseEntity<JsonNode> singleValueIn = rest.exchange(url("/api/v1/contract-years/2026/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 1, "filters", List.of(Map.of(
                        "field", "name", "operator", "IN", "value", List.of("查询合同")))), editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, singleValueIn.getStatusCode());
        assertTrue(singleValueIn.getBody().path("page").path("hasNext").asBoolean());

        ResponseEntity<JsonNode> duplicateValueInContinuation = rest.exchange(url("/api/v1/contract-years/2026/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 1,
                        "cursor", singleValueIn.getBody().path("page").path("nextCursor").asText(),
                        "filters", List.of(Map.of("field", "name", "operator", "IN", "value", List.of("查询合同", "查询合同")))),
                        editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, duplicateValueInContinuation.getStatusCode());
        assertEquals(1, duplicateValueInContinuation.getBody().path("items").size());
        assertFalse(singleValueIn.getBody().path("items").get(0).path("id").asText()
                .equals(duplicateValueInContinuation.getBody().path("items").get(0).path("id").asText()));

        String cursor = firstPage.getBody().path("page").path("nextCursor").asText();
        ResponseEntity<JsonNode> changedSort = rest.exchange(url("/api/v1/contract-years/2026/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 1, "cursor", cursor,
                        "sort", List.of(Map.of("field", "name", "direction", "ASC"))), editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, changedSort.getStatusCode());
        assertEquals("CONTRACT_CURSOR_INVALID", changedSort.getBody().path("code").asText());

        ResponseEntity<JsonNode> changedFilters = rest.exchange(url("/api/v1/contract-years/2026/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 1, "cursor", cursor,
                        "filters", List.of(Map.of("field", "name", "operator", "CONTAINS", "value", "查询"))), editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, changedFilters.getStatusCode());
        assertEquals("CONTRACT_CURSOR_INVALID", changedFilters.getBody().path("code").asText());
    }

    @Test
    void contractLibraryPagesAcrossYearsAndTreatsSearchAsLiteralText() {
        UUID previous = insertLibraryContract(2025, "LIB-2025-%1", "共享_名称", true, null, null);
        UUID current = insertLibraryContract(2026, "LIB-2026-02", "共享_名称", true, null, null);
        insertLibraryContract(2026, "LIB-2026-X1", "共享A名称", true, null, null);
        SessionCookies reader = login(READER_USERNAME);

        JsonNode first = libraryPage(reader, Map.of("search", "共享_", "limit", 1));
        assertEquals(current.toString(), first.path("items").get(0).path("id").asText());
        assertTrue(first.path("page").path("hasNext").asBoolean());
        String cursor = first.path("page").path("nextCursor").asText();
        JsonNode next = libraryPage(reader, Map.of("search", "共享_", "limit", 1, "cursor", cursor));
        assertEquals(previous.toString(), next.path("items").get(0).path("id").asText());
        assertFalse(next.path("page").path("hasNext").asBoolean());

        JsonNode literalNumber = libraryPage(reader, Map.of("search", "ｌｉｂ-2025-%"));
        assertEquals(1, literalNumber.path("items").size());
        assertEquals(previous.toString(), literalNumber.path("items").get(0).path("id").asText());
        JsonNode previousYear = libraryPage(reader, Map.of("year", 2025));
        assertEquals(1, previousYear.path("items").size());
        assertEquals(2025, previousYear.path("items").get(0).path("year").asInt());

        ResponseEntity<JsonNode> mismatchedCursor = rest.exchange(url("/api/v1/contracts/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("search", "共享_", "year", 2025, "cursor", cursor), reader.headers()), JsonNode.class);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, mismatchedCursor.getStatusCode());
        assertEquals("CONTRACT_CURSOR_INVALID", mismatchedCursor.getBody().path("code").asText());

        Map<String, Object> sortByName = Map.of("limit", 1, "search", "共享_",
                "sort", List.of(Map.of("field", "name", "direction", "ASC")));
        JsonNode sortedFirst = libraryPage(reader, sortByName);
        Map<String, Object> nextSort = new java.util.HashMap<>(sortByName);
        nextSort.put("cursor", sortedFirst.path("page").path("nextCursor").asText());
        JsonNode sortedSecond = libraryPage(reader, nextSort);
        List<String> expectedIds = java.util.stream.Stream.of(previous.toString(), current.toString()).sorted().toList();
        assertEquals(expectedIds, List.of(sortedFirst.path("items").get(0).path("id").asText(),
                sortedSecond.path("items").get(0).path("id").asText()));
    }

    @Test
    void budgetOnlyViewerGetsScopedActiveCrossYearOptionsWithoutSheetAccess() {
        UUID budgetViewerId = UUID.randomUUID();
        UUID department = UUID.randomUUID();
        insertUser(budgetViewerId, "budget.contract.reader", Set.of("BUDGET_VIEW"));
        jdbcTemplate.update("UPDATE user_data_scope SET scope_type = 'DEPARTMENT', scope_target_id = ? WHERE user_id = ?",
                department.toString(), budgetViewerId.toString());
        UUID previous = insertLibraryContract(2025, "LIB-2025-OPTION", "预算候选", true, department, null);
        UUID current = insertLibraryContract(2026, "LIB-2026-OPTION", "预算候选", true, department, null);
        insertLibraryContract(2026, "LIB-OUT-OF-SCOPE", "预算候选", true, UUID.randomUUID(), null);
        insertLibraryContract(2026, "LIB-INACTIVE", "预算候选", false, department, null);
        insertLibraryContract(2026, "LIB-PENDING", "预算候选", true, department, "PENDING");

        SessionCookies budgetViewer = login("budget.contract.reader");
        ResponseEntity<JsonNode> forbiddenSheet = rest.exchange(url("/api/v1/contracts/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of(), budgetViewer.headers()), JsonNode.class);
        assertEquals(HttpStatus.FORBIDDEN, forbiddenSheet.getStatusCode());
        SessionCookies contractOnlyViewer = login(READER_USERNAME);
        ResponseEntity<JsonNode> forbiddenOptions = rest.exchange(url("/api/v1/contracts/options"), HttpMethod.GET,
                new HttpEntity<>(contractOnlyViewer.headers()), JsonNode.class);
        assertEquals(HttpStatus.FORBIDDEN, forbiddenOptions.getStatusCode());

        JsonNode first = optionPage(budgetViewer, "?limit=1");
        assertEquals(current.toString(), first.path("items").get(0).path("id").asText());
        assertTrue(first.path("page").path("hasNext").asBoolean());
        String cursor = first.path("page").path("nextCursor").asText();
        JsonNode next = optionPage(budgetViewer, "?limit=1&cursor=" + cursor);
        assertEquals(previous.toString(), next.path("items").get(0).path("id").asText());
        assertFalse(next.path("page").path("hasNext").asBoolean());
        assertEquals(current.toString(), optionPage(budgetViewer, "?year=2026&search=option")
                .path("items").get(0).path("id").asText());
        ResponseEntity<JsonNode> annual = rest.exchange(url("/api/v1/contract-years/2026/options"), HttpMethod.GET,
                new HttpEntity<>(budgetViewer.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, annual.getStatusCode());
        assertEquals(1, annual.getBody().size());
        assertEquals(current.toString(), annual.getBody().get(0).path("id").asText());
    }

    private JsonNode libraryPage(SessionCookies reader, Map<String, Object> query) {
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/contracts/sheet/query"), HttpMethod.POST,
                new HttpEntity<>(query, reader.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private JsonNode optionPage(SessionCookies reader, String query) {
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/contracts/options" + query), HttpMethod.GET,
                new HttpEntity<>(reader.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private UUID insertLibraryContract(int year, String number, String name, boolean active, UUID department, String status) {
        jdbcTemplate.update("""
                INSERT IGNORE INTO fiscal_year (fiscal_year, status, created_at, created_by, updated_at, updated_by)
                VALUES (?, 'CLOSED', UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, year);
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO contract (id, fiscal_year, contract_number_raw, contract_number_normalized, name, active,
                    department_id, contract_status_code, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, id.toString(), year, number, ContractNumber.normalize(number), name, active,
                department == null ? null : department.toString(), status);
        return id;
    }

    private Map<String, Object> existingContract(JsonNode stored) {
        Map<String, Object> command = contract(stored.path("contractNumber").asText(), stored.path("name").asText());
        command.put("id", stored.path("id").asText());
        command.put("version", stored.path("version").asText());
        command.put("active", stored.path("active").asBoolean());
        return command;
    }

    private Map<String, Object> existingExecutionLine(
            JsonNode stored,
            String paymentStatus,
            String actualPaymentDate,
            String paymentAmountCents,
            boolean active) {
        Map<String, Object> command = executionLine(
                paymentStatus,
                actualPaymentDate,
                paymentAmountCents,
                nullableText(stored, "taxIncludedAmountCents"),
                nullableText(stored, "taxExcludedAmountCents"),
                nullableText(stored, "inputTaxAmountCents"));
        command.put("id", stored.path("id").asText());
        command.put("version", stored.path("version").asText());
        command.put("active", active);
        return command;
    }

    private String nullableText(JsonNode value, String field) {
        JsonNode child = value.path(field);
        return child.isMissingNode() || child.isNull() ? null : child.asText();
    }

    private Map<String, Object> contract(String contractNumber, String name) {
        return new java.util.LinkedHashMap<>(Map.of(
                "contractNumber", contractNumber,
                "name", name,
                "active", true,
                "executionLines", List.of()));
    }

    private Map<String, Object> executionLine(
            String paymentStatus,
            String actualPaymentDate,
            String paymentAmountCents,
            String taxIncludedAmountCents,
            String taxExcludedAmountCents,
            String inputTaxAmountCents) {
        java.util.LinkedHashMap<String, Object> line = new java.util.LinkedHashMap<>();
        line.put("paymentStatus", paymentStatus);
        if (actualPaymentDate != null) line.put("actualPaymentDate", actualPaymentDate);
        if (paymentAmountCents != null) line.put("paymentAmountCents", paymentAmountCents);
        if (taxIncludedAmountCents != null) line.put("taxIncludedAmountCents", taxIncludedAmountCents);
        if (taxExcludedAmountCents != null) line.put("taxExcludedAmountCents", taxExcludedAmountCents);
        if (inputTaxAmountCents != null) line.put("inputTaxAmountCents", inputTaxAmountCents);
        return line;
    }

    private Map<String, Object> clauseLine(
            int sortOrder,
            String text,
            String payableAmountCents,
            String paymentStatus,
            String paymentDate,
            Map<String, Object> lineFields) {
        java.util.LinkedHashMap<String, Object> line = new java.util.LinkedHashMap<>();
        line.put("sortOrder", sortOrder);
        line.put("active", true);
        if (lineFields != null) line.putAll(lineFields);
        java.util.LinkedHashMap<String, Object> clause = new java.util.LinkedHashMap<>();
        clause.put("text", text);
        clause.put("payableAmountCents", payableAmountCents);
        if (paymentStatus != null) clause.put("paymentStatus", paymentStatus);
        if (paymentDate != null) clause.put("paymentDate", paymentDate);
        line.put("clause", clause);
        return line;
    }

    private ResponseEntity<JsonNode> batchSave(SessionCookies session, String idempotencyKey, List<Map<String, Object>> items) {
        HttpHeaders headers = session.headers();
        headers.set("Idempotency-Key", idempotencyKey);
        return rest.exchange(url("/api/v1/contract-years/2026/sheet/batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", items), headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> clauseBatchSave(
            SessionCookies session, int year, String idempotencyKey, List<Map<String, Object>> items) {
        HttpHeaders headers = session.headers();
        headers.set("Idempotency-Key", idempotencyKey);
        return rest.exchange(url("/api/v1/contract-years/" + year + "/sheet/clause-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", items), headers), JsonNode.class);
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

    private void grantEditAuthorization(SessionCookies session) {
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/auth/edit-grant"), HttpMethod.POST,
                new HttpEntity<>(Map.of("password", PASSWORD), session.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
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
                    ON DUPLICATE KEY UPDATE id = id
                    """, permissionId, permission, permission);
            String persistedPermissionId = jdbcTemplate.queryForObject(
                    "SELECT id FROM iam_permission WHERE permission_code = ?", String.class, permission);
            jdbcTemplate.update("INSERT INTO role_permission (role_id, permission_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
                    roleId, persistedPermissionId);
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
}
