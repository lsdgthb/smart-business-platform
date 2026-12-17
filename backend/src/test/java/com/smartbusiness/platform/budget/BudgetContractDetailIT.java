package com.smartbusiness.platform.budget;

import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterAll;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class BudgetContractDetailIT {

    private static final UUID VIEWER_ID = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID VISIBLE_DEPARTMENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID HIDDEN_DEPARTMENT_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID CLOSING_ADMIN_ID = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final String USERNAME = "budget.detail.viewer";
    private static final String CLOSING_ADMIN_USERNAME = "budget.closing.admin";
    private static final String PASSWORD = "integration-only-password";
    private static final String EXTERNAL_JDBC_URL = System.getenv("BUDGET_DETAIL_TEST_JDBC_URL");
    private static final String EXTERNAL_USERNAME = System.getenv("BUDGET_DETAIL_TEST_USERNAME");
    private static final String EXTERNAL_PASSWORD = System.getenv("BUDGET_DETAIL_TEST_PASSWORD");

    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withUsername("platform_test")
            .withPassword("platform_test_password");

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
             var result = statement.executeQuery(
                     "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()")) {
            result.next();
            if (result.getInt(1) != 0) {
                throw new IllegalStateException("External budget-detail test schema must be empty");
            }
        } catch (java.sql.SQLException exception) {
            throw new IllegalStateException("Cannot verify external budget-detail test schema", exception);
        }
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
        jdbcTemplate.update("""
                INSERT INTO fiscal_year (fiscal_year, status, version, created_at, created_by, updated_at, updated_by)
                VALUES (2026, 'OPEN', 0, UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                ON DUPLICATE KEY UPDATE status = 'OPEN', version = 0, updated_at = UTC_TIMESTAMP(6), updated_by = 'test'
                """);
        insertViewer();
        insertClosingAdmin();
    }

    @Test
    void queryAddsDetailsAndMasksOutOfScopeContractDisplay() {
        String projectId = "30000000-0000-0000-0000-000000000004";
        String visibleContractId = "10000000-0000-0000-0000-000000000004";
        String hiddenContractId = "10000000-0000-0000-0000-000000000005";
        String legacyContractId = "10000000-0000-0000-0000-000000000006";
        insertContract(visibleContractId, 2025, "HT-2025-001", "可见跨年合同", VISIBLE_DEPARTMENT_ID);
        insertContract(hiddenContractId, 2025, "HT-2025-002", "不可见跨年合同", HIDDEN_DEPARTMENT_ID);
        insertContract(legacyContractId, 2026, "HT-2026-LEGACY", "旧月度合同", VISIBLE_DEPARTMENT_ID);
        jdbcTemplate.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, project_name, primary_category_code, secondary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                    quarter_three_total_cents, quarter_four_total_cents, active, model_version,
                    department_id, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, '新版查询项目', 'CAT_1_OPERATIONS',
                    'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS', 3000, 0, 0, 0, 0, TRUE, 'DETAIL', ?,
                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, projectId, VISIBLE_DEPARTMENT_ID.toString());
        jdbcTemplate.update("""
                INSERT INTO budget_contract_detail (
                    id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,
                    payment_status_code, payment_date, payment_amount_cents, write_off_amount_cents,
                    write_off_date, execution_remarks, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES
                    ('40000000-0000-0000-0000-000000000004', 2026, ?, 2025, ?,
                     'PAID', '2026-01-10', 1000, 100, '2026-01-11', '可见明细', TRUE, 2,
                     UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test'),
                    ('40000000-0000-0000-0000-000000000005', 2026, ?, 2025, ?,
                     'ACCRUED', NULL, 2000, 0, NULL, '不可见明细', TRUE, 3,
                     UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, projectId, visibleContractId, projectId, hiddenContractId);
        jdbcTemplate.update("""
                INSERT INTO budget_monthly_detail (
                    id, fiscal_year, budget_project_id, month_code, contract_id,
                    planned_amount_cents, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES ('50000000-0000-0000-0000-000000000004', 2026, ?, 'MONTH_01', ?,
                    321, TRUE, 4, UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, projectId, legacyContractId);

        SessionCookies viewer = login();
        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/budget-years/2026/projects/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 20), viewer.headers()), JsonNode.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode item = response.getBody().path("items").get(0);
        assertEquals(2, item.path("contractDetails").size());
        JsonNode visible = item.path("contractDetails").get(0);
        JsonNode hidden = item.path("contractDetails").get(1);
        assertEquals("2025", visible.path("contractFiscalYear").asText());
        assertEquals("AVAILABLE", visible.path("contractDisplayStatus").asText());
        assertEquals("HT-2025-001", visible.path("contractNumber").asText());
        assertEquals("可见跨年合同", visible.path("contractName").asText());
        assertEquals("900", visible.path("includedInAnnualBudgetCents").asText());
        assertEquals("LINKED_BUT_UNAVAILABLE", hidden.path("contractDisplayStatus").asText());
        assertTrue(hidden.path("contractNumber").isNull());
        assertTrue(hidden.path("contractName").isNull());
        assertEquals(1, item.path("legacyMonthlyDetails").size());
        assertEquals(1, item.path("monthlyDetails").size());
    }

    @Test
    void savesCrossYearMonthFreeDetailsAndReturnsExactServerFormulas() {
        String contractId = "10000000-0000-0000-0000-000000000014";
        insertContract(contractId, 2025, "HT-2025-SAVE-001", "跨年保存合同", VISIBLE_DEPARTMENT_ID);
        SessionCookies editor = editableSession();
        Map<String, Object> project = new java.util.LinkedHashMap<>();
        project.put("modelVersion", "DETAIL");
        project.put("projectName", "跨年新版预算");
        project.put("primaryCategoryCode", "CAT_4_SYSTEM_CONSTRUCTION");
        project.put("secondaryCategoryCode", "CAT_4_2_DEVELOPMENT_TESTING_NEW");
        project.put("itCategoryCode", "IT_DATA_CAPABILITY_BUILDING");
        project.put("businessGroupName", "数据组");
        project.put("ownerName", "张三");
        project.put("stockStatusCode", "STOCK_NEW");
        project.put("projectStartDate", "2026-01-01");
        project.put("expectedAcceptanceDate", "2026-12-31");
        project.put("previousYearExecutedCents", "123456");
        project.put("projectAmountCents", "56000000");
        project.put("approvalAmountCents", "55000000");
        project.put("quarterOneTotalCents", "10000000");
        project.put("quarterTwoTotalCents", "10000000");
        project.put("quarterThreeTotalCents", "10000000");
        project.put("quarterFourTotalCents", "4500026");
        project.put("budgetAmountDescription", "年度资本预算说明");
        project.put("fixedAssetBudgetExcludingTaxCents", "50000000");
        project.put("fixedAssetBudgetDescription", "固定资产预算说明");
        project.put("fixedAssetExecutedCents", "12000000");
        project.put("remarks", "资本项目备注");
        project.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        project.put("contractDetails", List.of(
                Map.of("contractFiscalYear", 2025, "contractId", contractId,
                        "paymentStatusCode", "PAID", "paymentDate", "2026-01-10",
                        "paymentAmountCents", "10000001", "writeOffAmountCents", "2500001",
                        "writeOffDate", "2026-01-11", "executionRemarks", "第一笔"),
                Map.of("contractFiscalYear", 2025, "contractId", contractId,
                        "paymentStatusCode", "ACCRUED", "paymentAmountCents", "24500025",
                        "writeOffAmountCents", "5000025", "executionRemarks", "第二笔")));

        ResponseEntity<JsonNode> saved = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(project)), withIdempotency(editor, "detail-save-success")),
                JsonNode.class);

        assertEquals(HttpStatus.OK, saved.getStatusCode());
        JsonNode item = saved.getBody().path("items").get(0);
        assertEquals("DETAIL", item.path("modelVersion").asText());
        assertEquals("34500026", item.path("annualExpectedExpenditureCents").asText());
        assertEquals("56000000", item.path("projectAmountCents").asText());
        assertEquals("55000000", item.path("approvalAmountCents").asText());
        assertEquals("数据组", item.path("businessGroupName").asText());
        assertEquals("张三", item.path("ownerName").asText());
        assertEquals("7500000", item.path("contractDetails").get(0).path("includedInAnnualBudgetCents").asText());
        assertEquals("19500000", item.path("contractDetails").get(1).path("includedInAnnualBudgetCents").asText());
        assertTrue(item.path("contractDetails").get(0).path("monthCode").isMissingNode());

        ResponseEntity<JsonNode> refreshed = rest.exchange(
                url("/api/v1/budget-years/2026/projects/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 20), editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, refreshed.getStatusCode());
        JsonNode reloaded = refreshed.getBody().path("items").get(0);
        assertEquals(item.path("id").asText(), reloaded.path("id").asText());
        assertEquals("34500026", reloaded.path("annualExpectedExpenditureCents").asText());
        assertEquals("CAT_4_SYSTEM_CONSTRUCTION", reloaded.path("primaryCategoryCode").asText());
        assertEquals("CAT_4_2_DEVELOPMENT_TESTING_NEW", reloaded.path("secondaryCategoryCode").asText());
        assertEquals("IT_DATA_CAPABILITY_BUILDING", reloaded.path("itCategoryCode").asText());
        assertEquals("数据组", reloaded.path("businessGroupName").asText());
        assertEquals("张三", reloaded.path("ownerName").asText());
        assertEquals("STOCK_NEW", reloaded.path("stockStatusCode").asText());
        assertEquals("2026-01-01", reloaded.path("projectStartDate").asText());
        assertEquals("2026-12-31", reloaded.path("expectedAcceptanceDate").asText());
        assertEquals("123456", reloaded.path("previousYearExecutedCents").asText());
        assertEquals("56000000", reloaded.path("projectAmountCents").asText());
        assertEquals("55000000", reloaded.path("approvalAmountCents").asText());
        assertEquals("年度资本预算说明", reloaded.path("budgetAmountDescription").asText());
        assertEquals("50000000", reloaded.path("fixedAssetBudgetExcludingTaxCents").asText());
        assertEquals("固定资产预算说明", reloaded.path("fixedAssetBudgetDescription").asText());
        assertEquals("12000000", reloaded.path("fixedAssetExecutedCents").asText());
        assertEquals("资本项目备注", reloaded.path("remarks").asText());
        assertEquals(2, reloaded.path("contractDetails").size());
        assertEquals("PAID", reloaded.path("contractDetails").get(0).path("paymentStatusCode").asText());
        assertEquals("2026-01-10", reloaded.path("contractDetails").get(0).path("paymentDate").asText());
        assertEquals("2026-01-11", reloaded.path("contractDetails").get(0).path("writeOffDate").asText());
        assertEquals("第一笔", reloaded.path("contractDetails").get(0).path("executionRemarks").asText());
        assertEquals("ACCRUED", reloaded.path("contractDetails").get(1).path("paymentStatusCode").asText());
        assertEquals("7500000", reloaded.path("contractDetails").get(0).path("includedInAnnualBudgetCents").asText());
        assertEquals("19500000", reloaded.path("contractDetails").get(1).path("includedInAnnualBudgetCents").asText());
    }

    @Test
    void requiresCapitalDatesAndRejectsPaymentStatusesOutsidePaidAndAccrued() {
        String contractId = "10000000-0000-0000-0000-000000000015";
        insertContract(contractId, 2025, "HT-2025-VALIDATION-001", "新版预算校验合同", VISIBLE_DEPARTMENT_ID);
        SessionCookies editor = editableSession();

        Map<String, Object> missingDates = new java.util.LinkedHashMap<>();
        missingDates.put("modelVersion", "DETAIL");
        missingDates.put("projectName", "缺少资本项目日期");
        missingDates.put("primaryCategoryCode", "CAT_4_SYSTEM_CONSTRUCTION");
        missingDates.put("secondaryCategoryCode", "CAT_4_1_DEVELOPMENT_TESTING_EXISTING");
        missingDates.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        missingDates.put("contractDetails", List.of(Map.of(
                "contractFiscalYear", 2025,
                "contractId", contractId,
                "paymentStatusCode", "PAID",
                "paymentAmountCents", "100")));

        ResponseEntity<JsonNode> missingDatesResponse = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(missingDates)),
                        withIdempotency(editor, "detail-capital-dates-required")),
                JsonNode.class);

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, missingDatesResponse.getStatusCode());
        assertEquals("CAPITAL_PROJECT_DATES_REQUIRED", missingDatesResponse.getBody().path("code").asText());

        Map<String, Object> unsupportedStatus = new java.util.LinkedHashMap<>();
        unsupportedStatus.put("modelVersion", "DETAIL");
        unsupportedStatus.put("projectName", "不得保存的无须支付状态");
        unsupportedStatus.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        unsupportedStatus.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        unsupportedStatus.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        unsupportedStatus.put("contractDetails", List.of(Map.of(
                "contractFiscalYear", 2025,
                "contractId", contractId,
                "paymentStatusCode", "NOT_REQUIRED",
                "paymentAmountCents", "100")));

        ResponseEntity<JsonNode> unsupportedStatusResponse = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(unsupportedStatus)),
                        withIdempotency(editor, "detail-payment-status-limited")),
                JsonNode.class);

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, unsupportedStatusResponse.getStatusCode());
        assertEquals("BUDGET_DETAIL_PAYMENT_STATUS_INVALID",
                unsupportedStatusResponse.getBody().path("code").asText());
        assertEquals(0, jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM budget_project
                WHERE project_name IN ('缺少资本项目日期', '不得保存的无须支付状态')
                """, Integer.class));
    }

    @Test
    void rejectsOutOfScopeContractBeforeWritingAnyBudgetRows() {
        String hiddenContractId = "10000000-0000-0000-0000-000000000024";
        insertContract(hiddenContractId, 2025, "HT-2025-HIDDEN-001", "范围外合同", HIDDEN_DEPARTMENT_ID);
        SessionCookies editor = editableSession();
        Map<String, Object> project = new java.util.LinkedHashMap<>();
        project.put("modelVersion", "DETAIL");
        project.put("projectName", "不得落库的预算");
        project.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        project.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        project.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        project.put("contractDetails", List.of(Map.of(
                "contractFiscalYear", 2025,
                "contractId", hiddenContractId,
                "paymentStatusCode", "PAID",
                "paymentAmountCents", "100")));

        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(project)), withIdempotency(editor, "detail-scope-denied")),
                JsonNode.class);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM budget_project WHERE project_name = '不得落库的预算'", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_contract_detail", Integer.class));
    }

    @Test
    void replaysMatchingDetailSaveAndRejectsChangedBodyForTheSameIdempotencyKey() {
        String contractId = "10000000-0000-0000-0000-000000000034";
        insertContract(contractId, 2025, "HT-2025-IDEMP-001", "幂等保存合同", VISIBLE_DEPARTMENT_ID);
        SessionCookies editor = editableSession();
        Map<String, Object> project = new java.util.LinkedHashMap<>();
        project.put("modelVersion", "DETAIL");
        project.put("projectName", "幂等新版预算");
        project.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        project.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        project.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        project.put("contractDetails", List.of(Map.of(
                "contractFiscalYear", 2025,
                "contractId", contractId,
                "paymentStatusCode", "PAID",
                "paymentAmountCents", "12345")));
        Map<String, Object> body = Map.of("items", List.of(project));
        String key = "detail-save-idempotency";

        ResponseEntity<JsonNode> first = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(body, withIdempotency(editor, key)), JsonNode.class);
        ResponseEntity<JsonNode> replay = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(body, withIdempotency(editor, key)), JsonNode.class);

        assertEquals(HttpStatus.OK, first.getStatusCode());
        assertEquals(first.getBody(), replay.getBody());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM budget_project WHERE project_name = '幂等新版预算'", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_contract_detail", Integer.class));

        Map<String, Object> changedProject = new java.util.LinkedHashMap<>(project);
        changedProject.put("remarks", "同一键但正文已改变");
        ResponseEntity<JsonNode> changed = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(changedProject)), withIdempotency(editor, key)),
                JsonNode.class);

        assertEquals(HttpStatus.CONFLICT, changed.getStatusCode());
        assertEquals("IDEMPOTENCY_KEY_REUSED", changed.getBody().path("code").asText());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_project", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_contract_detail", Integer.class));
    }

    @Test
    void rejectsClientOwnedFormulaFieldsWithoutWritingBudgetRows() {
        String contractId = "10000000-0000-0000-0000-000000000044";
        insertContract(contractId, 2025, "HT-2025-FORMULA-001", "公式字段保护合同", VISIBLE_DEPARTMENT_ID);
        SessionCookies editor = editableSession();
        Map<String, Object> project = new java.util.LinkedHashMap<>();
        project.put("modelVersion", "DETAIL");
        project.put("projectName", "公式字段不得落库");
        project.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        project.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        project.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        project.put("contractDetails", List.of(Map.of(
                "contractFiscalYear", 2025,
                "contractId", contractId,
                "paymentStatusCode", "PAID",
                "paymentAmountCents", "100")));

        Map<String, Object> projectFormula = new java.util.LinkedHashMap<>(project);
        projectFormula.put("annualExpectedExpenditureCents", "999999");
        ResponseEntity<JsonNode> projectRejected = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(projectFormula)),
                        withIdempotency(editor, "detail-project-formula-rejected")),
                JsonNode.class);

        assertEquals(HttpStatus.BAD_REQUEST, projectRejected.getStatusCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_project", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_contract_detail", Integer.class));

        Map<String, Object> detailFormula = new java.util.LinkedHashMap<>();
        detailFormula.put("contractFiscalYear", 2025);
        detailFormula.put("contractId", contractId);
        detailFormula.put("paymentStatusCode", "PAID");
        detailFormula.put("paymentAmountCents", "100");
        detailFormula.put("includedInAnnualBudgetCents", "1");
        Map<String, Object> detailProject = new java.util.LinkedHashMap<>(project);
        detailProject.put("contractDetails", List.of(detailFormula));
        ResponseEntity<JsonNode> detailRejected = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(detailProject)),
                        withIdempotency(editor, "detail-line-formula-rejected")),
                JsonNode.class);

        assertEquals(HttpStatus.BAD_REQUEST, detailRejected.getStatusCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_project", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_contract_detail", Integer.class));
    }

    @Test
    void isolatesUnconfirmedWriteOffAbovePaymentRuleWithoutWritingBudgetRows() {
        String contractId = "10000000-0000-0000-0000-000000000054";
        insertContract(contractId, 2025, "HT-2025-WRITEOFF-001", "待裁定核销合同", VISIBLE_DEPARTMENT_ID);
        SessionCookies editor = editableSession();
        Map<String, Object> project = new java.util.LinkedHashMap<>();
        project.put("modelVersion", "DETAIL");
        project.put("projectName", "待裁定核销不得落库");
        project.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        project.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        project.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        project.put("contractDetails", List.of(Map.of(
                "contractFiscalYear", 2025,
                "contractId", contractId,
                "paymentStatusCode", "PAID",
                "paymentAmountCents", "100",
                "writeOffAmountCents", "101")));

        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(project)),
                        withIdempotency(editor, "detail-write-off-rule-pending")),
                JsonNode.class);

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, response.getStatusCode());
        assertEquals("BUDGET_WRITE_OFF_RULE_PENDING", response.getBody().path("code").asText());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_project", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_contract_detail", Integer.class));
    }

    @Test
    void rejectsInactivePendingAndWrongYearContractsWithoutWritingBudgetRows() {
        String inactiveId = "10000000-0000-0000-0000-000000000064";
        String pendingId = "10000000-0000-0000-0000-000000000065";
        String wrongYearId = "10000000-0000-0000-0000-000000000066";
        insertContract(inactiveId, 2025, "HT-2025-INACTIVE-001", "已停用合同", VISIBLE_DEPARTMENT_ID);
        insertContract(pendingId, 2025, "HT-2025-PENDING-001", "待确认合同", VISIBLE_DEPARTMENT_ID);
        insertContract(wrongYearId, 2025, "HT-2025-YEAR-001", "年度不匹配合同", VISIBLE_DEPARTMENT_ID);
        jdbcTemplate.update("UPDATE contract SET active = FALSE WHERE id = ?", inactiveId);
        jdbcTemplate.update("UPDATE contract SET contract_status_code = 'PENDING' WHERE id = ?", pendingId);
        SessionCookies editor = editableSession();

        assertUnavailableContract(editor, inactiveId, 2025, "detail-inactive-contract");
        assertUnavailableContract(editor, pendingId, 2025, "detail-pending-contract");
        assertUnavailableContract(editor, wrongYearId, 2024, "detail-wrong-contract-year");

        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_project", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM budget_contract_detail", Integer.class));
    }

    @Test
    void savesBudgetSideChangesForAnUnchangedInvisibleLinkButRejectsAnInvisibleReplacement() {
        String projectId = "30000000-0000-0000-0000-000000000074";
        String detailId = "40000000-0000-0000-0000-000000000074";
        String linkedContractId = "10000000-0000-0000-0000-000000000074";
        String replacementContractId = "10000000-0000-0000-0000-000000000075";
        insertContract(linkedContractId, 2025, "HT-2025-HIDDEN-LINK", "已关联但不可见合同", HIDDEN_DEPARTMENT_ID);
        insertContract(replacementContractId, 2025, "HT-2025-HIDDEN-REPLACE", "不可见替换合同", HIDDEN_DEPARTMENT_ID);
        jdbcTemplate.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, project_name, primary_category_code, secondary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                    quarter_three_total_cents, quarter_four_total_cents, active, model_version, remarks,
                    department_id, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, '不可见关联差量项目', 'CAT_1_OPERATIONS',
                    'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS', 100, 0, 0, 0, 0, TRUE, 'DETAIL', '旧项目备注', ?,
                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, projectId, VISIBLE_DEPARTMENT_ID.toString());
        jdbcTemplate.update("""
                INSERT INTO budget_contract_detail (
                    id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,
                    payment_status_code, payment_amount_cents, execution_remarks, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 2025, ?, 'PAID', 100, '旧执行备注', TRUE, 0,
                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, detailId, projectId, linkedContractId);
        SessionCookies editor = editableSession();

        Map<String, Object> unchangedDetail = new java.util.LinkedHashMap<>();
        unchangedDetail.put("id", detailId);
        unchangedDetail.put("version", "0");
        unchangedDetail.put("contractFiscalYear", 2025);
        unchangedDetail.put("contractId", linkedContractId);
        unchangedDetail.put("paymentStatusCode", "PAID");
        unchangedDetail.put("paymentAmountCents", "100");
        unchangedDetail.put("executionRemarks", "新执行备注");
        Map<String, Object> project = new java.util.LinkedHashMap<>();
        project.put("id", projectId);
        project.put("version", "0");
        project.put("modelVersion", "DETAIL");
        project.put("projectName", "不可见关联差量项目");
        project.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        project.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        project.put("remarks", "新项目备注");
        project.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        project.put("contractDetails", List.of(unchangedDetail));

        ResponseEntity<JsonNode> saved = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(project)),
                        withIdempotency(editor, "detail-invisible-link-unchanged")),
                JsonNode.class);

        assertEquals(HttpStatus.OK, saved.getStatusCode());
        JsonNode savedProject = saved.getBody().path("items").get(0);
        JsonNode savedDetail = savedProject.path("contractDetails").get(0);
        assertEquals("新项目备注", savedProject.path("remarks").asText());
        assertEquals("新执行备注", savedDetail.path("executionRemarks").asText());
        assertEquals(linkedContractId, savedDetail.path("contractId").asText());
        assertEquals("LINKED_BUT_UNAVAILABLE", savedDetail.path("contractDisplayStatus").asText());

        Map<String, Object> replacementDetail = new java.util.LinkedHashMap<>(unchangedDetail);
        replacementDetail.put("version", savedDetail.path("version").asText());
        replacementDetail.put("contractId", replacementContractId);
        replacementDetail.put("executionRemarks", "不得落库的执行备注");
        Map<String, Object> replacementProject = new java.util.LinkedHashMap<>(project);
        replacementProject.put("version", savedProject.path("version").asText());
        replacementProject.put("remarks", "不得落库的项目备注");
        replacementProject.put("contractDetails", List.of(replacementDetail));

        ResponseEntity<JsonNode> rejected = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(replacementProject)),
                        withIdempotency(editor, "detail-invisible-link-replacement")),
                JsonNode.class);

        assertEquals(HttpStatus.FORBIDDEN, rejected.getStatusCode());
        ResponseEntity<JsonNode> refreshed = rest.exchange(
                url("/api/v1/budget-years/2026/projects/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 20), editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, refreshed.getStatusCode());
        JsonNode reloaded = refreshed.getBody().path("items").get(0);
        assertEquals("新项目备注", reloaded.path("remarks").asText());
        assertEquals("新执行备注", reloaded.path("contractDetails").get(0).path("executionRemarks").asText());
        assertEquals(linkedContractId, reloaded.path("contractDetails").get(0).path("contractId").asText());
    }

    @Test
    void differentialSaveUpdatesOneDetailWithoutRetiringOrDroppingTheOmittedSiblingFromFormula() {
        String projectId = "30000000-0000-0000-0000-000000000079";
        String changedDetailId = "40000000-0000-0000-0000-000000000079";
        String omittedDetailId = "40000000-0000-0000-0000-000000000078";
        String changedContractId = "10000000-0000-0000-0000-000000000079";
        String omittedContractId = "10000000-0000-0000-0000-000000000078";
        insertContract(changedContractId, 2025, "HT-2025-DELTA-CHANGED", "差量修改合同", VISIBLE_DEPARTMENT_ID);
        insertContract(omittedContractId, 2025, "HT-2025-DELTA-OMITTED", "差量保留合同", VISIBLE_DEPARTMENT_ID);
        insertDetailProject(projectId, "差量保存兄弟明细项目", "原项目备注");
        insertBudgetContractDetail(changedDetailId, projectId, changedContractId, "待修改明细");
        insertBudgetContractDetail(omittedDetailId, projectId, omittedContractId, "不得停用的明细");
        jdbcTemplate.update("UPDATE budget_contract_detail SET payment_amount_cents = 200 WHERE id = ?", omittedDetailId);
        SessionCookies editor = editableSession();

        Map<String, Object> changedDetail = new java.util.LinkedHashMap<>();
        changedDetail.put("id", changedDetailId);
        changedDetail.put("version", "0");
        changedDetail.put("contractFiscalYear", 2025);
        changedDetail.put("contractId", changedContractId);
        changedDetail.put("paymentStatusCode", "PAID");
        changedDetail.put("paymentAmountCents", "150");
        changedDetail.put("executionRemarks", "只修改这一条");
        Map<String, Object> project = new java.util.LinkedHashMap<>();
        project.put("id", projectId);
        project.put("version", "0");
        project.put("modelVersion", "DETAIL");
        project.put("projectName", "差量保存兄弟明细项目");
        project.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        project.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        project.put("remarks", "根记录同时修改");
        project.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        project.put("contractDetails", List.of(changedDetail));

        ResponseEntity<JsonNode> saved = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(project)),
                        withIdempotency(editor, "detail-differential-omitted-sibling")),
                JsonNode.class);

        assertEquals(HttpStatus.OK, saved.getStatusCode());
        JsonNode savedProject = saved.getBody().path("items").get(0);
        assertEquals("350", savedProject.path("annualExpectedExpenditureCents").asText());
        assertEquals(2, savedProject.path("contractDetails").size());
        JsonNode changed = findDetail(savedProject, changedDetailId);
        JsonNode omitted = findDetail(savedProject, omittedDetailId);
        assertEquals("150", changed.path("paymentAmountCents").asText());
        assertEquals("1", changed.path("version").asText());
        assertEquals("200", omitted.path("paymentAmountCents").asText());
        assertEquals("0", omitted.path("version").asText());
        assertTrue(omitted.path("active").asBoolean());
    }

    @Test
    void rollsBackTheWholeBatchForDetailOrProjectVersionConflicts() {
        String contractId = "10000000-0000-0000-0000-000000000084";
        String firstProjectId = "30000000-0000-0000-0000-000000000084";
        String secondProjectId = "30000000-0000-0000-0000-000000000085";
        String firstDetailId = "40000000-0000-0000-0000-000000000084";
        String secondDetailId = "40000000-0000-0000-0000-000000000085";
        insertContract(contractId, 2025, "HT-2025-CONFLICT-001", "版本冲突合同", VISIBLE_DEPARTMENT_ID);
        insertDetailProject(firstProjectId, "版本项目一", "旧项目备注一");
        insertDetailProject(secondProjectId, "版本项目二", "旧项目备注二");
        insertBudgetContractDetail(firstDetailId, firstProjectId, contractId, "旧执行备注一");
        insertBudgetContractDetail(secondDetailId, secondProjectId, contractId, "旧执行备注二");
        SessionCookies editor = editableSession();

        Map<String, Object> first = detailUpdate(
                firstProjectId, firstDetailId, contractId, "0", "0", "批次项目备注一", "批次执行备注一");
        Map<String, Object> staleDetail = detailUpdate(
                secondProjectId, secondDetailId, contractId, "0", "9", "批次项目备注二", "不得落库的执行备注二");
        ResponseEntity<JsonNode> detailConflict = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(first, staleDetail)),
                        withIdempotency(editor, "detail-version-conflict")),
                JsonNode.class);

        assertEquals(HttpStatus.CONFLICT, detailConflict.getStatusCode());
        assertEquals("OPTIMISTIC_LOCK_CONFLICT", detailConflict.getBody().path("code").asText());
        JsonNode afterDetailConflict = queryProjects(editor);
        assertEquals("旧项目备注一", findProject(afterDetailConflict, firstProjectId).path("remarks").asText());
        assertEquals("旧执行备注一", findProject(afterDetailConflict, firstProjectId)
                .path("contractDetails").get(0).path("executionRemarks").asText());
        assertEquals("旧项目备注二", findProject(afterDetailConflict, secondProjectId).path("remarks").asText());

        Map<String, Object> staleProject = detailUpdate(
                firstProjectId, firstDetailId, contractId, "9", "0", "不得落库的根备注", "不得落库的明细备注");
        ResponseEntity<JsonNode> projectConflict = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(staleProject)),
                        withIdempotency(editor, "detail-project-version-conflict")),
                JsonNode.class);

        assertEquals(HttpStatus.CONFLICT, projectConflict.getStatusCode());
        assertEquals("OPTIMISTIC_LOCK_CONFLICT", projectConflict.getBody().path("code").asText());
        JsonNode afterProjectConflict = queryProjects(editor);
        assertEquals("旧项目备注一", findProject(afterProjectConflict, firstProjectId).path("remarks").asText());
        assertEquals("旧执行备注一", findProject(afterProjectConflict, firstProjectId)
                .path("contractDetails").get(0).path("executionRemarks").asText());
    }

    @Test
    void convertsLegacyProjectExplicitlyAndSnapshotsCurrentHistoricalAmounts() {
        String projectId = "30000000-0000-0000-0000-000000000094";
        String legacyDetailId = "50000000-0000-0000-0000-000000000094";
        String legacyContractId = "10000000-0000-0000-0000-000000000094";
        String detailContractId = "10000000-0000-0000-0000-000000000095";
        insertContract(legacyContractId, 2026, "HT-2026-LEGACY-CONVERT", "旧月度关联合同", VISIBLE_DEPARTMENT_ID);
        insertContract(detailContractId, 2025, "HT-2025-DETAIL-CONVERT", "转换后的跨年合同", VISIBLE_DEPARTMENT_ID);
        jdbcTemplate.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, project_name, primary_category_code, secondary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                    quarter_three_total_cents, quarter_four_total_cents, write_off_amount_cents,
                    active, version, model_version, legacy_annual_expected_expenditure_cents,
                    legacy_project_write_off_cents, department_id,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, '待转换历史预算', 'CAT_1_OPERATIONS',
                    'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS', 1234567, 0, 0, 0, 0, 89012,
                    TRUE, 4, 'LEGACY', 111, 222, ?,
                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, projectId, VISIBLE_DEPARTMENT_ID.toString());
        jdbcTemplate.update("""
                INSERT INTO budget_monthly_detail (
                    id, fiscal_year, budget_project_id, month_code, contract_id,
                    planned_amount_cents, active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 'MONTH_01', ?, 777, TRUE, 3,
                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, legacyDetailId, projectId, legacyContractId);
        SessionCookies editor = editableSession();
        Map<String, Object> project = new java.util.LinkedHashMap<>();
        project.put("id", projectId);
        project.put("version", "4");
        project.put("modelVersion", "DETAIL");
        project.put("projectName", "已转换历史预算");
        project.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        project.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        project.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        project.put("contractDetails", List.of(
                Map.of("contractFiscalYear", 2025, "contractId", detailContractId,
                        "paymentStatusCode", "PAID", "paymentAmountCents", "1000001",
                        "executionRemarks", "转换明细一"),
                Map.of("contractFiscalYear", 2025, "contractId", detailContractId,
                        "paymentStatusCode", "ACCRUED", "paymentAmountCents", "2000002",
                        "executionRemarks", "转换明细二")));

        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(project)),
                        withIdempotency(editor, "detail-explicit-legacy-conversion")),
                JsonNode.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode converted = response.getBody().path("items").get(0);
        assertConvertedLegacySnapshot(converted, legacyDetailId);
        JsonNode refreshed = findProject(queryProjects(editor), projectId);
        assertConvertedLegacySnapshot(refreshed, legacyDetailId);
        assertEquals(3L, jdbcTemplate.queryForObject(
                "SELECT version FROM budget_monthly_detail WHERE id = ?", Long.class, legacyDetailId));
        assertEquals(777L, jdbcTemplate.queryForObject(
                "SELECT planned_amount_cents FROM budget_monthly_detail WHERE id = ?", Long.class, legacyDetailId));

        Map<String, Object> audit = jdbcTemplate.queryForMap("""
                SELECT before_json, after_json
                FROM audit_event
                WHERE entity_type = 'budget_project' AND entity_id = ? AND action = 'UPDATED'
                ORDER BY occurred_at DESC LIMIT 1
                """, projectId);
        String beforeJson = audit.get("before_json").toString();
        String afterJson = audit.get("after_json").toString();
        assertTrue(beforeJson.contains("\"modelVersion\": \"LEGACY\"")
                || beforeJson.contains("\"modelVersion\":\"LEGACY\""));
        assertTrue(beforeJson.contains("\"annualExpectedExpenditureCents\": \"1234567\"")
                || beforeJson.contains("\"annualExpectedExpenditureCents\":\"1234567\""));
        assertTrue(afterJson.contains("\"modelVersion\": \"DETAIL\"")
                || afterJson.contains("\"modelVersion\":\"DETAIL\""));
        assertTrue(afterJson.contains("\"legacyAnnualExpectedExpenditureCents\": \"1234567\"")
                || afterJson.contains("\"legacyAnnualExpectedExpenditureCents\":\"1234567\""));
        assertTrue(afterJson.contains("\"legacyProjectWriteOffCents\": \"89012\"")
                || afterJson.contains("\"legacyProjectWriteOffCents\":\"89012\""));
    }

    @Test
    void keepsLegacySnapshotsCurrentAndRejectsLegacyWritesToDetailProjects() {
        String legacyProjectId = "30000000-0000-0000-0000-000000000104";
        String detailProjectId = "30000000-0000-0000-0000-000000000105";
        jdbcTemplate.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, project_name, primary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                    quarter_three_total_cents, quarter_four_total_cents, write_off_amount_cents,
                    active, model_version, legacy_annual_expected_expenditure_cents,
                    legacy_project_write_off_cents, department_id,
                    created_at, created_by, updated_at, updated_by)
                VALUES
                    (?, 2026, '旧接口历史项目', 'CAT_1_OPERATIONS', 100, 0, 0, 0, 0, 10,
                     TRUE, 'LEGACY', 100, 10, ?, UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test'),
                    (?, 2026, '旧接口不得覆盖新版项目', 'CAT_1_OPERATIONS', 300, 0, 0, 0, 0, 30,
                     TRUE, 'DETAIL', 200, 20, ?, UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, legacyProjectId, VISIBLE_DEPARTMENT_ID.toString(),
                detailProjectId, VISIBLE_DEPARTMENT_ID.toString());
        SessionCookies editor = editableSession();

        Map<String, Object> legacyUpdate = new java.util.LinkedHashMap<>();
        legacyUpdate.put("id", legacyProjectId);
        legacyUpdate.put("version", "0");
        legacyUpdate.put("projectName", "旧接口历史项目已更新");
        legacyUpdate.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        legacyUpdate.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        legacyUpdate.put("annualExpectedExpenditureCents", "200");
        legacyUpdate.put("writeOffAmountCents", "20");
        legacyUpdate.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        legacyUpdate.put("monthlyDetails", List.of());
        ResponseEntity<JsonNode> legacySaved = rest.exchange(
                url("/api/v1/budget-years/2026/projects/batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(legacyUpdate)),
                        withIdempotency(editor, "legacy-snapshot-update")),
                JsonNode.class);

        assertEquals(HttpStatus.OK, legacySaved.getStatusCode());
        JsonNode savedLegacy = legacySaved.getBody().path("items").get(0);
        assertEquals("200", savedLegacy.path("annualExpectedExpenditureCents").asText());
        assertEquals("200", savedLegacy.path("legacyAnnualExpectedExpenditureCents").asText());
        assertEquals("20", savedLegacy.path("legacyProjectWriteOffCents").asText());

        Map<String, Object> detailOverwrite = new java.util.LinkedHashMap<>();
        detailOverwrite.put("id", detailProjectId);
        detailOverwrite.put("version", "0");
        detailOverwrite.put("projectName", "不得落库的旧接口名称");
        detailOverwrite.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        detailOverwrite.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        detailOverwrite.put("annualExpectedExpenditureCents", "999");
        detailOverwrite.put("writeOffAmountCents", "999");
        detailOverwrite.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        detailOverwrite.put("monthlyDetails", List.of());
        ResponseEntity<JsonNode> detailRejected = rest.exchange(
                url("/api/v1/budget-years/2026/projects/batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(detailOverwrite)),
                        withIdempotency(editor, "legacy-detail-rejected")),
                JsonNode.class);

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, detailRejected.getStatusCode());
        assertEquals("BUDGET_MODEL_VERSION_MISMATCH", detailRejected.getBody().path("code").asText());
        JsonNode refreshed = queryProjects(editor);
        JsonNode legacyReloaded = findProject(refreshed, legacyProjectId);
        assertEquals("200", legacyReloaded.path("legacyAnnualExpectedExpenditureCents").asText());
        assertEquals("20", legacyReloaded.path("legacyProjectWriteOffCents").asText());
        JsonNode detailReloaded = findProject(refreshed, detailProjectId);
        assertEquals("旧接口不得覆盖新版项目", detailReloaded.path("projectName").asText());
        assertEquals("300", detailReloaded.path("annualExpectedExpenditureCents").asText());
        assertEquals("30", detailReloaded.path("writeOffAmountCents").asText());
    }

    @Test
    void updatesLegacyNonFinancialFieldsThroughTheDetailEndpointWithoutAllowingDowngrade() {
        String legacyProjectId = "30000000-0000-0000-0000-000000000114";
        String detailProjectId = "30000000-0000-0000-0000-000000000115";
        jdbcTemplate.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, project_name, primary_category_code, secondary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                    quarter_three_total_cents, quarter_four_total_cents, write_off_amount_cents,
                    active, model_version, remarks, legacy_annual_expected_expenditure_cents,
                    legacy_project_write_off_cents, department_id,
                    created_at, created_by, updated_at, updated_by)
                VALUES
                    (?, 2026, '并行旧模型项目', 'CAT_1_OPERATIONS', 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
                     1234567, 1, 2, 3, 4, 89012, TRUE, 'LEGACY', '旧备注', 1234567, 89012, ?,
                     UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test'),
                    (?, 2026, '禁止降级的新模型项目', 'CAT_1_OPERATIONS', 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
                     3000003, 0, 0, 0, 0, 30, TRUE, 'DETAIL', '新版备注', 1234567, 89012, ?,
                     UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, legacyProjectId, VISIBLE_DEPARTMENT_ID.toString(),
                detailProjectId, VISIBLE_DEPARTMENT_ID.toString());
        SessionCookies editor = editableSession();
        Map<String, Object> legacyUpdate = new java.util.LinkedHashMap<>();
        legacyUpdate.put("id", legacyProjectId);
        legacyUpdate.put("version", "0");
        legacyUpdate.put("modelVersion", "LEGACY");
        legacyUpdate.put("projectName", "并行旧模型项目已改名");
        legacyUpdate.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        legacyUpdate.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        legacyUpdate.put("remarks", "只改非财务备注");
        legacyUpdate.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        legacyUpdate.put("contractDetails", List.of());

        ResponseEntity<JsonNode> legacySaved = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(legacyUpdate)),
                        withIdempotency(editor, "detail-endpoint-legacy-fields")),
                JsonNode.class);

        assertEquals(HttpStatus.OK, legacySaved.getStatusCode());
        JsonNode savedLegacy = legacySaved.getBody().path("items").get(0);
        assertEquals("LEGACY", savedLegacy.path("modelVersion").asText());
        assertEquals("并行旧模型项目已改名", savedLegacy.path("projectName").asText());
        assertEquals("只改非财务备注", savedLegacy.path("remarks").asText());
        assertEquals("1234567", savedLegacy.path("annualExpectedExpenditureCents").asText());
        assertEquals("1234567", savedLegacy.path("legacyAnnualExpectedExpenditureCents").asText());
        assertEquals("89012", savedLegacy.path("legacyProjectWriteOffCents").asText());

        Map<String, Object> downgrade = new java.util.LinkedHashMap<>(legacyUpdate);
        downgrade.put("id", detailProjectId);
        downgrade.put("projectName", "不得降级的新模型项目");
        downgrade.put("remarks", "不得落库的降级备注");
        ResponseEntity<JsonNode> downgradeRejected = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(downgrade)),
                        withIdempotency(editor, "detail-model-downgrade-rejected")),
                JsonNode.class);

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, downgradeRejected.getStatusCode());
        assertEquals("BUDGET_MODEL_VERSION_MISMATCH", downgradeRejected.getBody().path("code").asText());
        JsonNode detailReloaded = findProject(queryProjects(editor), detailProjectId);
        assertEquals("DETAIL", detailReloaded.path("modelVersion").asText());
        assertEquals("禁止降级的新模型项目", detailReloaded.path("projectName").asText());
        assertEquals("新版备注", detailReloaded.path("remarks").asText());
        assertEquals("3000003", detailReloaded.path("annualExpectedExpenditureCents").asText());
    }

    @Test
    void closingUsesTheEffectiveRootAnnualForMatchingAndMismatchingLegacyAndDetailProjects() {
        insertClosingProject("30000000-0000-0000-0000-000000000101", "旧模型匹配", "LEGACY", 100, 100);
        insertClosingProject("30000000-0000-0000-0000-000000000102", "旧模型不匹配", "LEGACY", 100, 99);
        insertClosingProject("30000000-0000-0000-0000-000000000103", "新模型匹配", "DETAIL", 300, 300);
        insertClosingProject("30000000-0000-0000-0000-000000000104", "新模型不匹配", "DETAIL", 300, 299);
        SessionCookies admin = editableSession(CLOSING_ADMIN_USERNAME);

        ResponseEntity<JsonNode> close = rest.exchange(
                url("/api/v1/admin/fiscal-years/2026/close"), HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "0"), withIdempotency(admin, "detail-model-closing")),
                JsonNode.class);

        assertEquals(HttpStatus.CONFLICT, close.getStatusCode());
        assertEquals("FISCAL_YEAR_CLOSE_BLOCKED", close.getBody().path("code").asText());
        JsonNode issues = close.getBody().path("closingIssues");
        assertEquals(2, issues.size());
        assertEquals(Set.of(
                        "30000000-0000-0000-0000-000000000102",
                        "30000000-0000-0000-0000-000000000104"),
                java.util.stream.StreamSupport.stream(issues.spliterator(), false)
                        .peek(issue -> assertEquals("BUDGET_QUARTER_TOTAL_MISMATCH", issue.path("code").asText()))
                        .map(issue -> issue.path("reference").asText())
                        .collect(java.util.stream.Collectors.toSet()));
    }

    private void insertClosingProject(
            String id, String name, String modelVersion, long annualExpected, long quarterOne) {
        jdbcTemplate.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, project_name, primary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents,
                    quarter_two_total_cents, quarter_three_total_cents, quarter_four_total_cents,
                    active, model_version, department_id, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 'CAT_1_OPERATIONS', ?, ?, 0, 0, 0,
                    TRUE, ?, ?, 0, UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, id, name, annualExpected, quarterOne, modelVersion, VISIBLE_DEPARTMENT_ID.toString());
    }

    private void assertConvertedLegacySnapshot(JsonNode project, String legacyDetailId) {
        assertEquals("DETAIL", project.path("modelVersion").asText());
        assertEquals("3000003", project.path("annualExpectedExpenditureCents").asText());
        assertEquals("1234567", project.path("legacyAnnualExpectedExpenditureCents").asText());
        assertEquals("89012", project.path("legacyProjectWriteOffCents").asText());
        assertEquals(2, project.path("contractDetails").size());
        assertEquals(1, project.path("legacyMonthlyDetails").size());
        assertEquals(legacyDetailId, project.path("legacyMonthlyDetails").get(0).path("id").asText());
        assertEquals("MONTH_01", project.path("legacyMonthlyDetails").get(0).path("monthCode").asText());
        assertEquals("777", project.path("legacyMonthlyDetails").get(0).path("plannedAmountCents").asText());
    }

    private void insertDetailProject(String projectId, String projectName, String remarks) {
        jdbcTemplate.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, project_name, primary_category_code, secondary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                    quarter_three_total_cents, quarter_four_total_cents, active, model_version, remarks,
                    department_id, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 'CAT_1_OPERATIONS', 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
                    100, 0, 0, 0, 0, TRUE, 'DETAIL', ?, ?,
                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, projectId, projectName, remarks, VISIBLE_DEPARTMENT_ID.toString());
    }

    private void insertBudgetContractDetail(
            String detailId, String projectId, String contractId, String executionRemarks) {
        jdbcTemplate.update("""
                INSERT INTO budget_contract_detail (
                    id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,
                    payment_status_code, payment_amount_cents, execution_remarks, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 2025, ?, 'PAID', 100, ?, TRUE, 0,
                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, detailId, projectId, contractId, executionRemarks);
    }

    private Map<String, Object> detailUpdate(
            String projectId,
            String detailId,
            String contractId,
            String projectVersion,
            String detailVersion,
            String projectRemarks,
            String detailRemarks) {
        Map<String, Object> detail = new java.util.LinkedHashMap<>();
        detail.put("id", detailId);
        detail.put("version", detailVersion);
        detail.put("contractFiscalYear", 2025);
        detail.put("contractId", contractId);
        detail.put("paymentStatusCode", "PAID");
        detail.put("paymentAmountCents", "100");
        detail.put("executionRemarks", detailRemarks);
        Map<String, Object> project = new java.util.LinkedHashMap<>();
        project.put("id", projectId);
        project.put("version", projectVersion);
        project.put("modelVersion", "DETAIL");
        project.put("projectName", projectId.endsWith("84") ? "版本项目一" : "版本项目二");
        project.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        project.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        project.put("remarks", projectRemarks);
        project.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        project.put("contractDetails", List.of(detail));
        return project;
    }

    private JsonNode queryProjects(SessionCookies session) {
        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/budget-years/2026/projects/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("limit", 20), session.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private JsonNode findProject(JsonNode page, String projectId) {
        for (JsonNode item : page.path("items")) {
            if (projectId.equals(item.path("id").asText())) return item;
        }
        throw new AssertionError("Missing budget project " + projectId);
    }

    private JsonNode findDetail(JsonNode project, String detailId) {
        for (JsonNode detail : project.path("contractDetails")) {
            if (detailId.equals(detail.path("id").asText())) return detail;
        }
        throw new AssertionError("Missing budget contract detail " + detailId);
    }

    private void assertUnavailableContract(
            SessionCookies editor, String contractId, int contractFiscalYear, String idempotencyKey) {
        Map<String, Object> project = new java.util.LinkedHashMap<>();
        project.put("modelVersion", "DETAIL");
        project.put("projectName", "不可用合同不得落库-" + idempotencyKey);
        project.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        project.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        project.put("departmentId", VISIBLE_DEPARTMENT_ID.toString());
        project.put("contractDetails", List.of(Map.of(
                "contractFiscalYear", contractFiscalYear,
                "contractId", contractId,
                "paymentStatusCode", "PAID",
                "paymentAmountCents", "100")));

        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(project)), withIdempotency(editor, idempotencyKey)),
                JsonNode.class);

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, response.getStatusCode());
        assertEquals("BUDGET_CONTRACT_UNAVAILABLE", response.getBody().path("code").asText());
    }

    private void insertViewer() {
        jdbcTemplate.update("""
                INSERT INTO iam_user (id, username, display_name, password_hash, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, VIEWER_ID.toString(), USERNAME, USERNAME, passwordEncoder.encode(PASSWORD));
        String roleId = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
                VALUES (?, 'ROLE_BUDGET_DETAIL_VIEWER', 'budget detail viewer', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, roleId);
        jdbcTemplate.update("INSERT INTO user_role (user_id, role_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
                VIEWER_ID.toString(), roleId);
        for (String permission : Set.of("BUDGET_VIEW", "BUDGET_EDIT")) {
            String permissionId = UUID.randomUUID().toString();
            jdbcTemplate.update("""
                    INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
                    VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                    """, permissionId, permission, permission);
            jdbcTemplate.update("""
                    INSERT INTO role_permission (role_id, permission_id, granted_at)
                    VALUES (?, ?, UTC_TIMESTAMP(6))
                    """, roleId, permissionId);
        }
        jdbcTemplate.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), VIEWER_ID.toString(), VISIBLE_DEPARTMENT_ID.toString());
    }

    private void insertClosingAdmin() {
        jdbcTemplate.update("""
                INSERT INTO iam_user (id, username, display_name, password_hash, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, CLOSING_ADMIN_ID.toString(), CLOSING_ADMIN_USERNAME, CLOSING_ADMIN_USERNAME,
                passwordEncoder.encode(PASSWORD));
        String roleId = UUID.randomUUID().toString();
        String permissionId = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
                VALUES (?, 'ROLE_BUDGET_CLOSING_ADMIN', 'budget closing admin', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, roleId);
        jdbcTemplate.update("INSERT INTO user_role (user_id, role_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
                CLOSING_ADMIN_ID.toString(), roleId);
        jdbcTemplate.update("""
                INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
                VALUES (?, 'YEAR_MANAGE', 'YEAR_MANAGE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, permissionId);
        jdbcTemplate.update("INSERT INTO role_permission (role_id, permission_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
                roleId, permissionId);
        jdbcTemplate.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'ALL', NULL, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), CLOSING_ADMIN_ID.toString());
    }

    private void insertContract(String id, int year, String number, String name, UUID departmentId) {
        jdbcTemplate.update("""
                INSERT INTO contract (
                    id, fiscal_year, contract_number_raw, contract_number_normalized, name, active,
                    department_id, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, ?, ?, ?, TRUE, ?, 0,
                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, id, year, number, number, name, departmentId.toString());
    }

    private SessionCookies login() {
        return login(USERNAME);
    }

    private SessionCookies login(String username) {
        SessionCookies csrf = csrf();
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/auth/login"), HttpMethod.POST,
                new HttpEntity<>(Map.of("username", username, "password", PASSWORD), csrf.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return csrf.withSession(cookie(response.getHeaders(), "SESSION"));
    }

    private SessionCookies editableSession() {
        return editableSession(USERNAME);
    }

    private SessionCookies editableSession(String username) {
        SessionCookies session = login(username);
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/auth/edit-grant"), HttpMethod.POST,
                new HttpEntity<>(Map.of("password", PASSWORD), session.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return session;
    }

    private HttpHeaders withIdempotency(SessionCookies session, String key) {
        HttpHeaders headers = session.headers();
        headers.set("Idempotency-Key", key);
        return headers;
    }

    private SessionCookies csrf() {
        ResponseEntity<JsonNode> response = rest.getForEntity(url("/api/v1/auth/csrf"), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return new SessionCookies(cookie(response.getHeaders(), "XSRF-TOKEN"), null,
                response.getBody().path("token").asText(), response.getBody().path("headerName").asText());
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
