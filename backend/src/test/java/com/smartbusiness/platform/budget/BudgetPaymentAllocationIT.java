package com.smartbusiness.platform.budget;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartbusiness.platform.year.FiscalYearService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises budget aggregate saves and payment allocation using the same authenticated HTTP boundary
 * used by the sheet UI. The suite deliberately verifies that actual payment facts stay on execution
 * lines and reach a project only through explicit, bounded allocations.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class BudgetPaymentAllocationIT {

    private static final UUID EDITOR_ID = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID READER_ID = UUID.fromString("66666666-6666-6666-6666-666666666666");
    private static final String EDITOR_USERNAME = "budget.editor";
    private static final String READER_USERNAME = "budget.reader";
    private static final String PASSWORD = "integration-only-password";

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
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TestRestTemplate rest;

    @LocalServerPort
    private int port;

    @BeforeEach
    void setUp() {
        deleteIfPresent("contract_payment_allocation");
        deleteIfPresent("budget_monthly_detail");
        deleteIfPresent("budget_project");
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
        jdbcTemplate.update("INSERT IGNORE INTO fiscal_year (fiscal_year, status, version, created_at, created_by, updated_at, updated_by) "
                + "VALUES (2027, 'OPEN', 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')");
        insertUser(EDITOR_ID, EDITOR_USERNAME, Set.of("CONTRACT_EDIT", "CONTRACT_VIEW", "BUDGET_EDIT", "BUDGET_VIEW", "YEAR_MANAGE"));
        insertUser(READER_ID, READER_USERNAME, Set.of("BUDGET_VIEW"));
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("UPDATE fiscal_year SET status = 'OPEN' WHERE fiscal_year = 2026");
    }

    @Test
    void savesMultipleMonthlyArrangementsForOneProjectMonthAndReturnsQuarterWarning() {
        SessionCookies editor = editableEditor();
        JsonNode contract = createContract(editor, "BUDGET-001", "预算合同", "10000");

        ResponseEntity<JsonNode> saved = saveProjects(editor, "multiple-monthly", List.of(project(
                "多月度安排", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "1000",
                List.of(monthly("MONTH_01", contract.path("id").asText(), "300"),
                        monthly("MONTH_01", contract.path("id").asText(), "400")))));

        assertEquals(HttpStatus.OK, saved.getStatusCode());
        JsonNode item = saved.getBody().path("items").get(0);
        assertEquals(2, item.path("monthlyDetails").size());
        assertEquals("QUARTER_TOTAL_MISMATCH", saved.getBody().path("warnings").get(0).path("code").asText());
        assertEquals("0", item.path("actualPaymentSummary").path("allocatedPaymentCents").asText());
    }

    @Test
    void pagesProjectsWithSignedCursorWithoutSplittingProjectAggregates() {
        SessionCookies editor = editableEditor();
        ResponseEntity<JsonNode> saved = saveProjects(editor, "offset-page-projects", List.of(
                project("分页项目甲", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100", List.of()),
                project("分页项目乙", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100", List.of()),
                project("分页项目丙", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100", List.of())));
        assertEquals(HttpStatus.OK, saved.getStatusCode());

        ResponseEntity<JsonNode> first = queryProjects(editor, 2, null);
        assertEquals(HttpStatus.OK, first.getStatusCode());
        assertEquals(2, first.getBody().path("items").size());
        assertTrue(first.getBody().path("page").path("hasNext").asBoolean());
        String nextCursor = first.getBody().path("page").path("nextCursor").asText();
        assertFalse(nextCursor.isBlank());

        ResponseEntity<JsonNode> second = queryProjects(editor, 2, nextCursor);
        assertEquals(HttpStatus.OK, second.getStatusCode());
        assertEquals(1, second.getBody().path("items").size());
        assertFalse(second.getBody().path("page").path("hasNext").asBoolean());
        assertTrue(second.getBody().path("page").path("nextCursor").isNull());
        assertFalse(first.getBody().path("items").get(0).path("id").asText()
                .equals(second.getBody().path("items").get(0).path("id").asText()));
        assertFalse(first.getBody().path("items").get(1).path("id").asText()
                .equals(second.getBody().path("items").get(0).path("id").asText()));

        String forgedCursor = (nextCursor.charAt(0) == 'A' ? "B" : "A") + nextCursor.substring(1);
        ResponseEntity<JsonNode> forged = queryProjects(editor, 2, forgedCursor);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, forged.getStatusCode());
        assertEquals("BUDGET_CURSOR_INVALID", forged.getBody().path("code").asText());
    }

    @Test
    void rejectsCrossYearInactiveAndPendingContractReferencesAndOnlyOffersEligibleContracts() {
        SessionCookies editor = editableEditor();
        JsonNode active = createContract(editor, "BUDGET-002", "活跃合同", "10000");
        JsonNode inactive = createContract(editor, "BUDGET-003", "停用合同", "10000");
        JsonNode pending = createContract(editor, "BUDGET-008", "待匹配合同", "10000");
        deactivateContract(editor, inactive);
        jdbcTemplate.update("UPDATE contract SET contract_status_code = 'PENDING' WHERE id = ?", pending.path("id").asText());
        String nextYearContractId = insertContract(2027, "BUDGET-2027", true);

        ResponseEntity<JsonNode> options = rest.exchange(url("/api/v1/contract-years/2026/options"), HttpMethod.GET,
                new HttpEntity<>(editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, options.getStatusCode());
        assertEquals(active.path("id").asText(), options.getBody().get(0).path("id").asText());
        assertEquals(1, options.getBody().size());

        ResponseEntity<JsonNode> inactiveRejected = saveProjects(editor, "inactive-contract", List.of(project(
                "停用合同预算", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100",
                List.of(monthly("MONTH_01", inactive.path("id").asText(), "100")))));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, inactiveRejected.getStatusCode());
        assertEquals("BUDGET_CONTRACT_UNAVAILABLE", inactiveRejected.getBody().path("code").asText());

        ResponseEntity<JsonNode> pendingRejected = saveProjects(editor, "pending-contract", List.of(project(
                "待匹配合同预算", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100",
                List.of(monthly("MONTH_01", pending.path("id").asText(), "100")))));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, pendingRejected.getStatusCode());
        assertEquals("BUDGET_CONTRACT_UNAVAILABLE", pendingRejected.getBody().path("code").asText());

        ResponseEntity<JsonNode> crossYearRejected = saveProjects(editor, "cross-year-contract", List.of(project(
                "跨年合同预算", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100",
                List.of(monthly("MONTH_01", nextYearContractId, "100")))));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, crossYearRejected.getStatusCode());
        assertEquals("BUDGET_CONTRACT_UNAVAILABLE", crossYearRejected.getBody().path("code").asText());
    }

    @Test
    void enforcesBudgetCategoryHierarchyAndCapitalProjectDates() {
        SessionCookies editor = editableEditor();

        ResponseEntity<JsonNode> missingSecondary = saveProjects(editor, "missing-secondary", List.of(project(
                "缺少二级", "CAT_1_OPERATIONS", null, "100", List.of())));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, missingSecondary.getStatusCode());
        assertEquals("BUDGET_CATEGORY_SECONDARY_REQUIRED", missingSecondary.getBody().path("code").asText());

        Map<String, Object> noCapitalDates = project("资本性缺日期", "CAT_4_SYSTEM_CONSTRUCTION",
                "CAT_4_1_DEVELOPMENT_TESTING_EXISTING", "100", List.of());
        ResponseEntity<JsonNode> capitalRejected = saveProjects(editor, "capital-dates", List.of(noCapitalDates));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, capitalRejected.getStatusCode());
        assertEquals("CAPITAL_PROJECT_DATES_REQUIRED", capitalRejected.getBody().path("code").asText());

        Map<String, Object> reversedDates = project("资本性日期倒置", "CAT_4_SYSTEM_CONSTRUCTION",
                "CAT_4_1_DEVELOPMENT_TESTING_EXISTING", "100", List.of());
        reversedDates.put("projectStartDate", "2026-08-01");
        reversedDates.put("expectedAcceptanceDate", "2026-07-31");
        ResponseEntity<JsonNode> reversedRejected = saveProjects(editor, "capital-date-order", List.of(reversedDates));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, reversedRejected.getStatusCode());
        assertEquals("CAPITAL_PROJECT_DATE_ORDER_INVALID", reversedRejected.getBody().path("code").asText());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "CAT_5_INFRASTRUCTURE_INTEGRATION",
            "CAT_6_STANDARD_SOFTWARE",
            "CAT_7_OFFICE_EQUIPMENT"})
    void allowsEachSecondaryOptionalCapitalCategoryWithoutSecondaryCategory(String primaryCategory) {
        SessionCookies editor = editableEditor();
        Map<String, Object> project = project("二级可选-" + primaryCategory, primaryCategory, null, "100", List.of());
        project.put("projectStartDate", "2026-01-01");
        project.put("expectedAcceptanceDate", "2026-12-31");

        ResponseEntity<JsonNode> saved = saveProjects(editor, "secondary-optional-" + primaryCategory, List.of(project));

        assertEquals(HttpStatus.OK, saved.getStatusCode());
    }

    @Test
    void allocatesOnePaidExecutionLineAcrossProjectsWithoutDuplicatingActualPayment() {
        SessionCookies editor = editableEditor();
        JsonNode contract = createContract(editor, "BUDGET-004", "分摊合同", "10000");
        String executionLineId = contract.path("executionLines").get(0).path("id").asText();
        JsonNode saved = saveProjects(editor, "create-projects", List.of(
                project("项目甲", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100",
                        List.of(monthly("MONTH_01", contract.path("id").asText(), "100"))),
                project("项目乙", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100",
                        List.of(monthly("MONTH_01", contract.path("id").asText(), "100"))))).getBody();
        String firstDetail = saved.path("items").get(0).path("monthlyDetails").get(0).path("id").asText();
        String secondDetail = saved.path("items").get(1).path("monthlyDetails").get(0).path("id").asText();

        ResponseEntity<JsonNode> first = allocate(editor, "allocate-first", firstDetail, executionLineId, "4000");
        ResponseEntity<JsonNode> second = allocate(editor, "allocate-second", secondDetail, executionLineId, "6000");
        assertEquals(HttpStatus.OK, first.getStatusCode());
        assertEquals("6000", first.getBody().path("remainingUnallocatedCents").asText());
        assertEquals(HttpStatus.OK, second.getStatusCode());
        assertEquals("0", second.getBody().path("remainingUnallocatedCents").asText());

        JsonNode queried = queryProjects(editor, 50).getBody();
        assertEquals("4000", projectByName(queried, "项目甲").path("actualPaymentSummary").path("allocatedPaymentCents").asText());
        assertEquals("6000", projectByName(queried, "项目乙").path("actualPaymentSummary").path("allocatedPaymentCents").asText());
        assertEquals(10_000L, jdbcTemplate.queryForObject("SELECT SUM(allocation_amount_cents) FROM contract_payment_allocation WHERE active = TRUE", Long.class));
        assertEquals(10_000L, jdbcTemplate.queryForObject("SELECT payment_amount_cents FROM contract_execution_line WHERE id = ?", Long.class, executionLineId));
    }

    @Test
    void rejectsAllocationBeyondPaidAmountAndAcrossYears() {
        SessionCookies editor = editableEditor();
        JsonNode contract = createContract(editor, "BUDGET-005", "限额合同", "10000");
        String executionLineId = contract.path("executionLines").get(0).path("id").asText();
        JsonNode project = saveProjects(editor, "limit-project", List.of(project("限额项目", "CAT_1_OPERATIONS",
                "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100", List.of(monthly("MONTH_01", contract.path("id").asText(), "100"))))).getBody();
        String detailId = project.path("items").get(0).path("monthlyDetails").get(0).path("id").asText();

        ResponseEntity<JsonNode> exceeds = allocate(editor, "allocation-too-large", detailId, executionLineId, "10001");
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, exceeds.getStatusCode());
        assertEquals("PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT", exceeds.getBody().path("code").asText());

        ResponseEntity<JsonNode> crossYear = rest.exchange(url("/api/v1/budget-years/2027/payment-allocations"), HttpMethod.POST,
                new HttpEntity<>(Map.of("monthlyDetailId", detailId, "executionLineId", executionLineId, "allocationAmountCents", "1"),
                        withIdempotency(editor, "allocation-cross-year")), JsonNode.class);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, crossYear.getStatusCode());
        assertEquals("BUDGET_MONTHLY_DETAIL_UNAVAILABLE", crossYear.getBody().path("code").asText());
    }

    @Test
    void rejectsAllocationWhenAssociatedPaidContractIsLaterDeactivatedOrSetPending() {
        SessionCookies editor = editableEditor();
        JsonNode contract = createContract(editor, "BUDGET-009", "生命周期分摊合同", "10000");
        String executionLineId = contract.path("executionLines").get(0).path("id").asText();
        JsonNode saved = saveProjects(editor, "lifecycle-allocation-project", List.of(project(
                "生命周期分摊预算", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100",
                List.of(monthly("MONTH_01", contract.path("id").asText(), "100"))))).getBody();
        String detailId = saved.path("items").get(0).path("monthlyDetails").get(0).path("id").asText();

        jdbcTemplate.update("UPDATE contract SET active = FALSE WHERE id = ?", contract.path("id").asText());
        ResponseEntity<JsonNode> inactive = allocate(editor, "allocation-inactive-contract", detailId, executionLineId, "1");
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, inactive.getStatusCode());
        assertEquals("PAID_EXECUTION_LINE_UNAVAILABLE", inactive.getBody().path("code").asText());

        jdbcTemplate.update("UPDATE contract SET active = TRUE, contract_status_code = 'PENDING' WHERE id = ?",
                contract.path("id").asText());
        ResponseEntity<JsonNode> pending = allocate(editor, "allocation-pending-contract", detailId, executionLineId, "1");
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, pending.getStatusCode());
        assertEquals("PAID_EXECUTION_LINE_UNAVAILABLE", pending.getBody().path("code").asText());
    }

    @Test
    void serializesConcurrentAllocationsAndAllowsOnlyOneToConsumeTheSameRemainingAmount() throws Exception {
        SessionCookies editor = editableEditor();
        JsonNode contract = createContract(editor, "BUDGET-006", "并发合同", "10000");
        String executionLineId = contract.path("executionLines").get(0).path("id").asText();
        JsonNode saved = saveProjects(editor, "concurrent-projects", List.of(
                project("并发项目甲", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100",
                        List.of(monthly("MONTH_01", contract.path("id").asText(), "100"))),
                project("并发项目乙", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100",
                        List.of(monthly("MONTH_01", contract.path("id").asText(), "100"))))).getBody();
        String firstDetail = saved.path("items").get(0).path("monthlyDetails").get(0).path("id").asText();
        String secondDetail = saved.path("items").get(1).path("monthlyDetails").get(0).path("id").asText();

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<JsonNode>> first = executor.submit(allocationRequest(editor, "concurrent-first", firstDetail, executionLineId, "6000"));
            Future<ResponseEntity<JsonNode>> second = executor.submit(allocationRequest(editor, "concurrent-second", secondDetail, executionLineId, "6000"));
            List<HttpStatusCode> statuses = List.of(await(first).getStatusCode(), await(second).getStatusCode());
            assertEquals(1, statuses.stream().filter(HttpStatus.OK::equals).count());
            assertEquals(1, statuses.stream().filter(HttpStatus.UNPROCESSABLE_ENTITY::equals).count());
        }
        assertEquals(6_000L, jdbcTemplate.queryForObject("SELECT SUM(allocation_amount_cents) FROM contract_payment_allocation WHERE active = TRUE", Long.class));
    }

    @Test
    void appliesReadWriteScopeEditGrantIdempotencyAndOptimisticVersionGuards() {
        SessionCookies reader = login(READER_USERNAME);
        ResponseEntity<JsonNode> readerWrite = saveProjects(reader, "reader-write", List.of(project(
                "越权写入", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100", List.of())));
        assertEquals(HttpStatus.FORBIDDEN, readerWrite.getStatusCode());

        SessionCookies editorWithoutGrant = login(EDITOR_USERNAME);
        ResponseEntity<JsonNode> withoutGrant = saveProjects(editorWithoutGrant, "without-grant", List.of(project(
                "无编辑授权", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100", List.of())));
        assertEquals(HttpStatus.FORBIDDEN, withoutGrant.getStatusCode());
        assertEquals("EDIT_GRANT_REQUIRED", withoutGrant.getBody().path("code").asText());

        SessionCookies editor = editableEditor();
        UUID departmentId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        JsonNode scopedContract = createContract(editor, "BUDGET-007", "范围分摊合同", "10000");
        Map<String, Object> scopedAllocationProject = project("范围分摊预算", "CAT_1_OPERATIONS",
                "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100", List.of(monthly("MONTH_01",
                        scopedContract.path("id").asText(), "100")));
        scopedAllocationProject.put("departmentId", departmentId.toString());
        ResponseEntity<JsonNode> scopedAllocationSaved = saveProjects(editor, "allocation-scope-project", List.of(scopedAllocationProject));
        assertEquals(HttpStatus.OK, scopedAllocationSaved.getStatusCode());
        String scopedDetailId = scopedAllocationSaved.getBody().path("items").get(0)
                .path("monthlyDetails").get(0).path("id").asText();

        ResponseEntity<JsonNode> created = saveProjects(editor, "idempotent-project", List.of(project(
                "幂等项目", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100", List.of())));
        ResponseEntity<JsonNode> replay = saveProjects(editor, "idempotent-project", List.of(project(
                "幂等项目", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100", List.of())));
        assertEquals(HttpStatus.OK, created.getStatusCode());
        assertEquals(HttpStatus.OK, replay.getStatusCode());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_project WHERE project_name = '幂等项目'", Integer.class));

        JsonNode persisted = created.getBody().path("items").get(0);
        Map<String, Object> update = project("幂等项目", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "200", List.of());
        update.put("id", persisted.path("id").asText());
        update.put("version", persisted.path("version").asText());
        ResponseEntity<JsonNode> firstUpdate = saveProjects(editor, "version-first", List.of(update));
        assertEquals(HttpStatus.OK, firstUpdate.getStatusCode());
        ResponseEntity<JsonNode> stale = saveProjects(editor, "version-stale", List.of(update));
        assertEquals(HttpStatus.CONFLICT, stale.getStatusCode());
        assertEquals("OPTIMISTIC_LOCK_CONFLICT", stale.getBody().path("code").asText());

        jdbcTemplate.update("DELETE FROM user_data_scope WHERE user_id = ?", EDITOR_ID.toString());
        jdbcTemplate.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), EDITOR_ID.toString(), departmentId.toString());
        SessionCookies scopedEditor = editableEditor();
        ResponseEntity<JsonNode> outOfScope = saveProjects(scopedEditor, "scope-denied", List.of(project(
                "无范围预算", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100", List.of())));
        assertEquals(HttpStatus.FORBIDDEN, outOfScope.getStatusCode());
        Map<String, Object> inScope = project("有范围预算", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100", List.of());
        inScope.put("departmentId", departmentId.toString());
        ResponseEntity<JsonNode> allowed = saveProjects(scopedEditor, "scope-allowed", List.of(inScope));
        assertEquals(HttpStatus.OK, allowed.getStatusCode());

        jdbcTemplate.update("UPDATE contract SET department_id = ? WHERE id = ?",
                UUID.fromString("22222222-2222-2222-2222-222222222222").toString(), scopedContract.path("id").asText());
        ResponseEntity<JsonNode> allocationOutsideContractScope = allocate(scopedEditor, "allocation-contract-scope-denied",
                scopedDetailId, scopedContract.path("executionLines").get(0).path("id").asText(), "1");
        assertEquals(HttpStatus.FORBIDDEN, allocationOutsideContractScope.getStatusCode());
    }

    @Test
    void blocksYearClosingWhenQuarterTotalsDoNotMatchAnnualExpectedExpenditure() {
        SessionCookies editor = editableEditor();
        ResponseEntity<JsonNode> saved = saveProjects(editor, "closing-warning", List.of(project(
                "关闭阻断项目", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "100", List.of())));
        assertEquals(HttpStatus.OK, saved.getStatusCode());
        assertEquals("QUARTER_TOTAL_MISMATCH", saved.getBody().path("warnings").get(0).path("code").asText());

        ResponseEntity<JsonNode> close = rest.exchange(url("/api/v1/admin/fiscal-years/2026/close"), HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "0"), withIdempotency(editor, "close-quarter-mismatch")), JsonNode.class);
        assertEquals(HttpStatus.CONFLICT, close.getStatusCode());
        assertEquals("FISCAL_YEAR_CLOSE_BLOCKED", close.getBody().path("code").asText());
        assertEquals("BUDGET_QUARTER_TOTAL_MISMATCH", close.getBody().path("closingIssues").get(0).path("code").asText());
    }

    private Callable<ResponseEntity<JsonNode>> allocationRequest(
            SessionCookies session, String idempotencyKey, String detailId, String executionLineId, String cents) {
        return () -> allocate(session, idempotencyKey, detailId, executionLineId, cents);
    }

    private ResponseEntity<JsonNode> await(Future<ResponseEntity<JsonNode>> future) throws InterruptedException, ExecutionException {
        return future.get();
    }

    private JsonNode createContract(SessionCookies session, String number, String name, String paymentCents) {
        Map<String, Object> execution = new java.util.LinkedHashMap<>();
        execution.put("paymentStatus", "PAID");
        execution.put("actualPaymentDate", "2026-01-10");
        execution.put("paymentAmountCents", paymentCents);
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/contract-years/2026/sheet/batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(Map.of("contractNumber", number, "name", name,
                        "active", true, "executionLines", List.of(execution)))), withIdempotency(session, "contract-" + number)), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody().path("items").get(0);
    }

    private void deactivateContract(SessionCookies session, JsonNode existing) {
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/contract-years/2026/sheet/batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(Map.of("id", existing.path("id").asText(),
                        "version", existing.path("version").asText(), "contractNumber", existing.path("contractNumber").asText(),
                        "name", existing.path("name").asText(), "active", false, "executionLines", List.of()))),
                        withIdempotency(session, "deactivate-" + existing.path("id").asText())), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
    }

    private ResponseEntity<JsonNode> saveProjects(SessionCookies session, String idempotencyKey, List<Map<String, Object>> projects) {
        return rest.exchange(url("/api/v1/budget-years/2026/projects/batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", projects), withIdempotency(session, idempotencyKey)), JsonNode.class);
    }

    private ResponseEntity<JsonNode> queryProjects(SessionCookies session, int limit) {
        return queryProjects(session, limit, null);
    }

    private ResponseEntity<JsonNode> queryProjects(SessionCookies session, int limit, String cursor) {
        Map<String, Object> request = new java.util.LinkedHashMap<>();
        request.put("limit", limit);
        if (cursor != null) request.put("cursor", cursor);
        return rest.exchange(url("/api/v1/budget-years/2026/projects/query"), HttpMethod.POST,
                new HttpEntity<>(request, session.headers()), JsonNode.class);
    }

    private ResponseEntity<JsonNode> allocate(
            SessionCookies session, String idempotencyKey, String detailId, String executionLineId, String cents) {
        return rest.exchange(url("/api/v1/budget-years/2026/payment-allocations"), HttpMethod.POST,
                new HttpEntity<>(Map.of("monthlyDetailId", detailId, "executionLineId", executionLineId,
                        "allocationAmountCents", cents), withIdempotency(session, idempotencyKey)), JsonNode.class);
    }

    private Map<String, Object> project(
            String name, String primaryCategory, String secondaryCategory, String annualExpectedExpenditureCents,
            List<Map<String, Object>> monthlyDetails) {
        Map<String, Object> project = new java.util.LinkedHashMap<>();
        project.put("projectName", name);
        project.put("primaryCategoryCode", primaryCategory);
        if (secondaryCategory != null) project.put("secondaryCategoryCode", secondaryCategory);
        project.put("annualExpectedExpenditureCents", annualExpectedExpenditureCents);
        project.put("quarterOneTotalCents", "0");
        project.put("quarterTwoTotalCents", "0");
        project.put("quarterThreeTotalCents", "0");
        project.put("quarterFourTotalCents", "0");
        project.put("monthlyDetails", monthlyDetails);
        return project;
    }

    private Map<String, Object> monthly(String monthCode, String contractId, String plannedAmountCents) {
        return Map.of("monthCode", monthCode, "contractId", contractId, "plannedAmountCents", plannedAmountCents);
    }

    private JsonNode projectByName(JsonNode page, String name) {
        for (JsonNode item : page.path("items")) {
            if (name.equals(item.path("projectName").asText())) return item;
        }
        throw new AssertionError("Budget project not found: " + name);
    }

    private SessionCookies editableEditor() {
        SessionCookies session = login(EDITOR_USERNAME);
        grantEditAuthorization(session);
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

    private void grantEditAuthorization(SessionCookies session) {
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/auth/edit-grant"), HttpMethod.POST,
                new HttpEntity<>(Map.of("password", PASSWORD), session.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
    }

    private HttpHeaders withIdempotency(SessionCookies session, String idempotencyKey) {
        HttpHeaders headers = session.headers();
        headers.set("Idempotency-Key", idempotencyKey);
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
                    ON DUPLICATE KEY UPDATE id = id
                    """, permissionId, permission, permission);
            String persistedPermissionId = jdbcTemplate.queryForObject(
                    "SELECT id FROM iam_permission WHERE permission_code = ?", String.class, permission);
            jdbcTemplate.update("INSERT INTO role_permission (role_id, permission_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
                    roleId, persistedPermissionId);
        }
    }

    private String insertContract(int year, String number, boolean active) {
        String id = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO contract (id, fiscal_year, contract_number_raw, contract_number_normalized, name, active,
                                      version, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, id, year, number, number, number, active);
        return id;
    }

    private void deleteIfPresent(String table) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name = ?
                """, Integer.class, table);
        if (count != null && count > 0) jdbcTemplate.update("DELETE FROM " + table);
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
