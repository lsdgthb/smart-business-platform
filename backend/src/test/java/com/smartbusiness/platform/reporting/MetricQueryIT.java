package com.smartbusiness.platform.reporting;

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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises reporting through the public HTTP boundary. It proves that every reporting request is
 * bound to the authenticated scope and can use only registry-owned metric plans.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class MetricQueryIT {

    private static final UUID READER_ID = UUID.fromString("12121212-1212-1212-1212-121212121212");
    private static final UUID VISIBLE_DEPARTMENT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID HIDDEN_DEPARTMENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String USERNAME = "report.reader";
    private static final String PASSWORD = "integration-only-password";
    private static final String EXTERNAL_JDBC_URL = System.getenv("REPORTING_TEST_JDBC_URL");
    private static final String EXTERNAL_USERNAME = System.getenv("REPORTING_TEST_USERNAME");
    private static final String EXTERNAL_PASSWORD = System.getenv("REPORTING_TEST_PASSWORD");

    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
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
                throw new IllegalStateException("External reporting test schema must be empty");
            }
        } catch (java.sql.SQLException exception) {
            throw new IllegalStateException("Cannot verify external reporting test schema", exception);
        }
    }

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private TestRestTemplate rest;
    @LocalServerPort private int port;

    @BeforeEach
    void setUp() {
        deleteIfPresent("incident_contract");
        deleteIfPresent("incident_budget_project");
        deleteIfPresent("business_incident");
        deleteIfPresent("contract_payment_allocation");
        deleteIfPresent("budget_contract_detail");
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
        insertReader();
        seedVisibleAndHiddenFacts();
    }

    @Test
    void rejectsUnknownMetricArbitraryDslFieldsOperatorsSqlAndExcessiveLimit() {
        SessionCookies session = login();

        assertProblem(query(session, Map.of("metricId", "NOT_REGISTERED", "year", 2026)), "METRIC_NOT_REGISTERED");
        assertProblem(query(session, Map.of("metricId", "CONTRACT_PAID; DROP TABLE contract", "year", 2026)), "METRIC_NOT_REGISTERED");
        assertMalformed(query(session, Map.of("metricId", "CONTRACT_PAID", "year", 2026,
                "dataScope", Map.of("kind", "ALL"))));
        assertMalformed(query(session, Map.of("metricId", "CONTRACT_PAID", "year", 2026,
                "filters", List.of(Map.of("field", "CONTRACT_STATUS", "operator", "EQ", "values", List.of("PENDING"),
                        "unknownFilterField", "rejected")))));
        assertProblem(query(session, Map.of("metricId", "CONTRACT_PAID", "year", 2026,
                "filters", List.of(Map.of("field", "departmentId", "operator", "EQ", "values", List.of(VISIBLE_DEPARTMENT.toString()))))),
                "METRIC_FILTER_NOT_ALLOWED");
        assertProblem(query(session, Map.of("metricId", "CONTRACT_PAID", "year", 2026,
                "filters", List.of(Map.of("field", "CONTRACT_STATUS", "operator", "GT", "values", List.of("PENDING"))))),
                "METRIC_OPERATOR_NOT_ALLOWED");
        assertProblem(query(session, Map.of("metricId", "CONTRACT_PAID", "year", 2026, "limit", 101)), "METRIC_LIMIT_NOT_ALLOWED");
        assertProblem(query(session, Map.of("metricId", "CONTRACT_PAID", "year", 2026, "groupBy", "DEPARTMENT")),
                "METRIC_DIMENSION_NOT_ALLOWED");
    }

    @Test
    void computesPaymentOnlyFromItsAuthoritativeFactSourceAndProvidesMetadata() {
        SessionCookies session = login();

        String visibleProjectId = jdbcTemplate.queryForObject(
                "SELECT id FROM budget_project WHERE project_name = '可见预算'", String.class);
        String visibleContractId = jdbcTemplate.queryForObject(
                "SELECT id FROM contract WHERE name = '可见合同'", String.class);
        String visiblePaidLineId = jdbcTemplate.queryForObject("""
                SELECT l.id FROM contract_execution_line l
                JOIN contract c ON c.id = l.contract_id
                WHERE c.name = '可见合同' AND l.payment_status = 'PAID'
                """, String.class);
        jdbcTemplate.update("UPDATE budget_project SET model_version = 'DETAIL' WHERE id = ?", visibleProjectId);
        String detailTargetId = insertBudgetContractDetail(visibleProjectId, visibleContractId, 5_000L);
        insertDetailAllocation(detailTargetId, visiblePaidLineId, 800L);

        ResponseEntity<JsonNode> contractPaidResponse = query(session, Map.of("metricId", "CONTRACT_PAID", "year", 2026));
        assertEquals(HttpStatus.OK, contractPaidResponse.getStatusCode());
        JsonNode contractPaid = contractPaidResponse.getBody();
        assertEquals("5000", contractPaid.path("rows").get(0).path("amountCents").asText());

        ResponseEntity<JsonNode> projectResponse = query(session, Map.of("metricId", "BUDGET_PROJECT_PAID", "year", 2026));
        assertEquals(HttpStatus.OK, projectResponse.getStatusCode());
        JsonNode projectPaid = projectResponse.getBody();
        assertEquals("2000", projectPaid.path("rows").get(0).path("amountCents").asText());
        assertEquals("CNY_CENTS", projectPaid.path("unit").asText());
        assertTrue(projectPaid.path("calculation").asText().contains("支付分摊"));
        assertTrue(projectPaid.path("sources").get(0).asText().contains("contract_payment_allocation"));
        assertFalse(projectPaid.path("asOf").asText().isBlank());
        assertEquals("DEPARTMENT", projectPaid.path("scope").path("kind").asText());
        assertEquals(VISIBLE_DEPARTMENT.toString(), projectPaid.path("scope").path("departmentIds").get(0).asText());
    }

    @Test
    void attributesCrossYearActualPaymentToItsPaymentDateYear() {
        jdbcTemplate.update("""
                INSERT INTO fiscal_year (fiscal_year, status, version, created_at, created_by, updated_at, updated_by)
                VALUES (2025, 'OPEN', 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                ON DUPLICATE KEY UPDATE status = VALUES(status)
                """);
        String contractId = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO contract (id, fiscal_year, contract_number_raw, contract_number_normalized, name, active,
                                      total_amount_cents, department_id, version,
                                      created_at, created_by, updated_at, updated_by)
                VALUES (?, 2025, 'CROSS-YEAR-PAID', 'CROSS-YEAR-PAID', '跨年实付合同', TRUE,
                        1234, ?, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, contractId, VISIBLE_DEPARTMENT.toString());
        insertExecutionLine(contractId, "2026-04-10", 1_234L, "PAID");
        SessionCookies session = login();

        JsonNode paidIn2026 = query(session, Map.of(
                "metricId", "CONTRACT_PAID", "year", 2026, "groupBy", "MONTH", "limit", 12)).getBody();
        JsonNode paidIn2025 = query(session, Map.of(
                "metricId", "CONTRACT_PAID", "year", 2025, "groupBy", "MONTH", "limit", 12)).getBody();

        assertEquals(1_234L, groupAmount(paidIn2026.path("rows"), "2026-04"));
        assertEquals("READY", paidIn2026.path("dataState").asText());
        assertEquals("NO_RECORDS_IN_SCOPE", paidIn2025.path("dataState").asText());
        assertEquals(0, paidIn2025.path("rows").size());
    }

    @Test
    void annualExpectedUsesVisibleDetailRowsAndLegacyEffectiveRootOnce() {
        String visibleContractId = jdbcTemplate.queryForObject(
                "SELECT id FROM contract WHERE name = '可见合同'", String.class);
        String detailProjectId = insertProject("可见新版预算", "CAT_1_OPERATIONS", VISIBLE_DEPARTMENT, 99_999L);
        jdbcTemplate.update("UPDATE budget_project SET model_version = 'DETAIL' WHERE id = ?", detailProjectId);
        insertBudgetContractDetail(detailProjectId, visibleContractId, 10_000L);
        insertBudgetContractDetail(detailProjectId, visibleContractId, 2_345L);
        SessionCookies session = login();

        ResponseEntity<JsonNode> response = query(session, Map.of(
                "metricId", "BUDGET_ANNUAL_EXPECTED", "year", 2026));

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("21345", response.getBody().path("rows").get(0).path("amountCents").asText());
        assertTrue(response.getBody().path("calculation").asText().contains("新版"));
        assertTrue(response.getBody().path("calculation").asText().contains("历史"));
        assertEquals(List.of("budget_project", "budget_contract_detail"),
                java.util.stream.StreamSupport.stream(response.getBody().path("sources").spliterator(), false)
                        .map(JsonNode::asText).toList());
    }

    @Test
    void payableAndAccrualUseVisibleClauseFactsWithoutFallingBackToLegacyRootAmounts() {
        String visibleContractId = jdbcTemplate.queryForObject(
                "SELECT id FROM contract WHERE name = '可见合同'", String.class);
        List<String> lineIds = jdbcTemplate.queryForList("""
                SELECT id FROM contract_execution_line
                WHERE contract_id = ? ORDER BY actual_payment_date IS NULL, id
                """, String.class, visibleContractId);
        jdbcTemplate.update("""
                UPDATE contract_execution_line
                SET payable_amount_cents = 3000, accrual_amount_cents = 700
                WHERE id = ?
                """, lineIds.get(0));
        jdbcTemplate.update("""
                UPDATE contract_execution_line
                SET payable_amount_cents = 4000, accrual_amount_cents = 1100
                WHERE id = ?
                """, lineIds.get(1));
        SessionCookies session = login();

        JsonNode payable = query(session, Map.of(
                "metricId", "CONTRACT_PAYABLE", "year", 2026)).getBody();
        JsonNode accrual = query(session, Map.of(
                "metricId", "CONTRACT_ACCRUAL", "year", 2026)).getBody();
        JsonNode exposure = query(session, Map.of(
                "metricId", "CONTRACT_EXPOSURE", "year", 2026)).getBody();

        assertEquals("7000", payable.path("rows").get(0).path("amountCents").asText());
        assertEquals("1800", accrual.path("rows").get(0).path("amountCents").asText());
        assertEquals("2000", exposure.path("rows").get(0).path("amountCents").asText());
        assertEquals("v2", payable.path("definitionVersion").asText());
        assertEquals("v2", accrual.path("definitionVersion").asText());
        assertEquals("v2", exposure.path("definitionVersion").asText());
    }

    @Test
    void distinguishesNotEstimatedZeroAndEmptyDatabaseForTheSameMetric() {
        SessionCookies session = login();
        jdbcTemplate.update("UPDATE business_incident SET estimated_impact_cents = NULL WHERE title = '可见异常'");

        JsonNode notEstimated = query(session, Map.of(
                "metricId", "INCIDENT_ESTIMATED_IMPACT", "year", 2026)).getBody();
        assertEquals("NOT_ESTIMATED", notEstimated.path("dataState").asText());
        assertEquals(0, notEstimated.path("rows").size());

        jdbcTemplate.update("UPDATE business_incident SET estimated_impact_cents = 0 WHERE title = '可见异常'");
        JsonNode zero = query(session, Map.of(
                "metricId", "INCIDENT_ESTIMATED_IMPACT", "year", 2026)).getBody();
        assertEquals("ZERO", zero.path("dataState").asText());
        assertEquals("0", zero.path("rows").get(0).path("amountCents").asText());

        jdbcTemplate.update("DELETE FROM business_incident");
        JsonNode empty = query(session, Map.of(
                "metricId", "INCIDENT_ESTIMATED_IMPACT", "year", 2026)).getBody();
        assertEquals("EMPTY_DATABASE", empty.path("dataState").asText());
        assertEquals(0, empty.path("rows").size());
    }

    @Test
    void overviewAndDetailReapplyTheAuthenticatedScopeAndPublishMetricContext() {
        jdbcTemplate.update("""
                INSERT INTO fiscal_year (fiscal_year, status, version, created_at, created_by, updated_at, updated_by)
                VALUES (2025, 'OPEN', 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                ON DUPLICATE KEY UPDATE status = VALUES(status)
                """);
        insertProject(2025, "上年可见预算", "CAT_1_OPERATIONS", VISIBLE_DEPARTMENT, 7_000L);
        SessionCookies session = login();

        ResponseEntity<JsonNode> overview = rest.exchange(url("/api/v1/reporting/overview?year=2026"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, overview.getStatusCode());
        assertEquals(List.of(2024, 2025, 2026, 2027, 2028),
                java.util.stream.StreamSupport.stream(overview.getBody().path("comparisonYears").spliterator(), false)
                        .map(JsonNode::asInt).toList());
        JsonNode annualExpected = metric(overview.getBody(), "BUDGET_ANNUAL_EXPECTED");
        assertEquals("7000", yearPoint(annualExpected, 2025).path("amountCents").asText());
        assertEquals("9000", yearPoint(annualExpected, 2026).path("amountCents").asText());
        assertEquals("READY", yearPoint(annualExpected, 2026).path("dataState").asText());
        assertEquals("NO_RECORDS_IN_SCOPE", yearPoint(annualExpected, 2024).path("dataState").asText());
        JsonNode contractTotal = metric(overview.getBody(), "CONTRACT_TOTAL");
        assertEquals("NONE", contractTotal.path("appliedQuery").path("groupBy").asText());
        assertEquals("10000", contractTotal.path("rows").get(0).path("amountCents").asText());
        assertEquals("CNY_CENTS", contractTotal.path("unit").asText());
        assertFalse(contractTotal.path("calculation").asText().isBlank());
        assertFalse(contractTotal.path("sources").isEmpty());
        assertFalse(contractTotal.path("asOf").asText().isBlank());
        assertEquals("DEPARTMENT", contractTotal.path("scope").path("kind").asText());
        JsonNode monthlyContractPaid = metric(overview.getBody(), "CONTRACT_PAID");
        assertEquals("MONTH", monthlyContractPaid.path("appliedQuery").path("groupBy").asText());
        assertEquals("2026-02", monthlyContractPaid.path("rows").get(0).path("group").asText());
        assertEquals("5000", monthlyContractPaid.path("rows").get(0).path("amountCents").asText());
        JsonNode budgetCategories = metric(overview.getBody(), "BUDGET_ANNUAL_EXPECTED");
        assertEquals("PRIMARY_CATEGORY", budgetCategories.path("appliedQuery").path("groupBy").asText());
        assertEquals("CAT_1_OPERATIONS", budgetCategories.path("rows").get(0).path("group").asText());
        assertEquals("9000", budgetCategories.path("rows").get(0).path("amountCents").asText());

        ResponseEntity<JsonNode> details = rest.exchange(url("/api/v1/reporting/details/query"), HttpMethod.POST,
                new HttpEntity<>(Map.of("metricId", "CONTRACT_PAID", "year", 2026, "limit", 10), session.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, details.getStatusCode());
        assertEquals(1, details.getBody().path("rows").size());
        assertEquals("可见合同", details.getBody().path("rows").get(0).path("subjectLabel").asText());
        assertEquals("5000", details.getBody().path("rows").get(0).path("amountCents").asText());
        assertEquals("DEPARTMENT", details.getBody().path("scope").path("kind").asText());
        assertFalse(details.getBody().toString().contains("隐藏合同"));
    }

    @Test
    void boundsEveryGroupedAggregateAndReconcilesQuarterlyProjectDetails() {
        SessionCookies session = login();
        insertProject("第二可见预算", "CAT_2_PROJECT", VISIBLE_DEPARTMENT, 9_000L);
        String visibleContractId = jdbcTemplate.queryForObject(
                "SELECT id FROM contract WHERE name = '可见合同'", String.class);
        insertExecutionLine(visibleContractId, "2026-03-10", 2_000L, "PAID");

        JsonNode categories = query(session, Map.of(
                "metricId", "BUDGET_ANNUAL_EXPECTED", "year", 2026, "groupBy", "PRIMARY_CATEGORY", "limit", 1)).getBody();
        assertEquals(1, categories.path("rows").size());
        assertEquals("CAT_1_OPERATIONS", categories.path("rows").get(0).path("group").asText());

        JsonNode months = query(session, Map.of(
                "metricId", "CONTRACT_PAID", "year", 2026, "groupBy", "MONTH", "limit", 1)).getBody();
        assertEquals(1, months.path("rows").size());
        assertEquals("2026-02", months.path("rows").get(0).path("group").asText());

        JsonNode quarters = query(session, Map.of(
                "metricId", "BUDGET_QUARTER_PLANNED", "year", 2026, "limit", 2)).getBody();
        assertEquals(2, quarters.path("rows").size());
        assertEquals("Q1", quarters.path("rows").get(0).path("group").asText());
        assertEquals("Q2", quarters.path("rows").get(1).path("group").asText());

        JsonNode allQuarters = query(session, Map.of(
                "metricId", "BUDGET_QUARTER_PLANNED", "year", 2026, "limit", 4)).getBody().path("rows");
        assertEquals(4, allQuarters.size());

        ResponseEntity<JsonNode> detailResponse = details(session, Map.of(
                "metricId", "BUDGET_QUARTER_PLANNED", "year", 2026, "limit", 10));
        assertEquals(HttpStatus.OK, detailResponse.getStatusCode());
        JsonNode visibleProjectRows = detailResponse.getBody().path("rows");
        assertEquals(8, visibleProjectRows.size());
        assertEquals("1000", detailRow(visibleProjectRows, "可见预算", "Q1").path("amountCents").asText());
        assertEquals("3000", detailRow(visibleProjectRows, "可见预算", "Q4").path("amountCents").asText());
        for (String period : List.of("Q1", "Q2", "Q3", "Q4")) {
            assertEquals(groupAmount(allQuarters, period), detailTotal(visibleProjectRows, period));
        }
    }

    @Test
    void paginatesTwentySixSameNamedQuarterlyProjectsAtProjectBoundariesAndReconcilesEveryQuarter() {
        SessionCookies session = login();
        String sharedProjectName = "同名预算项目";
        jdbcTemplate.update("UPDATE budget_project SET project_name = ? WHERE project_name = '可见预算'", sharedProjectName);
        for (int index = 1; index <= 25; index++) {
            insertProject(sharedProjectName, "CAT_1_OPERATIONS", VISIBLE_DEPARTMENT, 9_000L + index);
        }

        JsonNode aggregates = query(session, Map.of(
                "metricId", "BUDGET_QUARTER_PLANNED", "year", 2026, "limit", 4)).getBody().path("rows");
        List<JsonNode> pages = new java.util.ArrayList<>();
        String cursor = null;
        String detailAsOf = null;
        for (int page = 0; page < 3; page++) {
            Map<String, Object> request = new java.util.HashMap<>();
            request.put("metricId", "BUDGET_QUARTER_PLANNED");
            request.put("year", 2026);
            request.put("limit", 50);
            if (cursor != null) request.put("cursor", cursor);
            if (detailAsOf != null) request.put("asOf", detailAsOf);
            ResponseEntity<JsonNode> response = details(session, request);
            assertEquals(HttpStatus.OK, response.getStatusCode());
            JsonNode body = response.getBody();
            if (detailAsOf == null) detailAsOf = body.path("asOf").asText();
            JsonNode rows = body.path("rows");
            assertWholeQuarterlyProjects(rows);
            pages.add(rows);
            if (page < 2) {
                assertTrue(body.path("hasNext").asBoolean());
                cursor = body.path("nextCursor").asText();
                assertFalse(cursor.isBlank());
            } else {
                assertFalse(body.path("hasNext").asBoolean());
                assertTrue(body.path("nextCursor").isNull());
            }
        }

        assertEquals(48, pages.get(0).size());
        assertEquals(48, pages.get(1).size());
        assertEquals(8, pages.get(2).size());
        List<JsonNode> allRows = pages.stream().flatMap(rows -> {
            List<JsonNode> result = new java.util.ArrayList<>();
            rows.forEach(result::add);
            return result.stream();
        }).toList();
        assertEquals(104, allRows.size());
        Map<String, List<JsonNode>> rowsBySubjectId = allRows.stream().collect(java.util.stream.Collectors.groupingBy(
                row -> row.path("subjectId").asText(), java.util.LinkedHashMap::new, java.util.stream.Collectors.toList()));
        assertEquals(26, rowsBySubjectId.size());
        assertEquals(Set.of(sharedProjectName), allRows.stream().map(row -> row.path("subjectLabel").asText())
                .collect(java.util.stream.Collectors.toSet()));
        for (List<JsonNode> projectRows : rowsBySubjectId.values()) {
            assertEquals(List.of("Q1", "Q2", "Q3", "Q4"), projectRows.stream().map(row -> row.path("period").asText()).toList());
        }
        for (String period : List.of("Q1", "Q2", "Q3", "Q4")) {
            assertEquals(groupAmount(aggregates, period), detailTotal(allRows, period));
        }
    }

    @Test
    void filtersPaidDetailsByLiteralMonthAndPagesWithACutoffBoundCursor() {
        String visibleContractId = jdbcTemplate.queryForObject(
                "SELECT id FROM contract WHERE name = '可见合同'", String.class);
        insertExecutionLine(visibleContractId, "2026-02-12", 100L, "PAID");
        insertExecutionLine(visibleContractId, "2026-02-13", 200L, "PAID");
        insertExecutionLine(visibleContractId, "2026-03-01", 900L, "PAID");
        SessionCookies session = login();
        String asOf = "2026-02-28T16:00:00Z";
        Map<String, Object> filter = Map.of(
                "field", "PAYMENT_MONTH", "operator", "EQ", "values", List.of("2026-02"));

        JsonNode aggregate = query(session, Map.of(
                "metricId", "CONTRACT_PAID", "year", 2026, "asOf", asOf, "filters", List.of(filter))).getBody();
        assertEquals("5300", aggregate.path("rows").get(0).path("amountCents").asText());

        ResponseEntity<JsonNode> firstResponse = details(session, Map.of(
                "metricId", "CONTRACT_PAID", "year", 2026, "asOf", asOf,
                "filters", List.of(filter), "limit", 1));
        assertEquals(HttpStatus.OK, firstResponse.getStatusCode());
        JsonNode first = firstResponse.getBody();
        assertTrue(first.path("hasNext").asBoolean());
        assertEquals(1, first.path("rows").size());
        assertTrue(first.path("rows").get(0).path("isEstimated").asBoolean());
        assertEquals("5300", first.path("selectedTotalCents").asText());
        assertEquals("READY", first.path("dataState").asText());
        String cursor = first.path("nextCursor").asText();
        assertFalse(cursor.isBlank());

        ResponseEntity<JsonNode> secondResponse = details(session, Map.of(
                "metricId", "CONTRACT_PAID", "year", 2026, "asOf", asOf,
                "filters", List.of(filter), "limit", 1, "cursor", cursor));
        assertEquals(HttpStatus.OK, secondResponse.getStatusCode());
        assertEquals(1, secondResponse.getBody().path("rows").size());
        assertEquals("5300", secondResponse.getBody().path("selectedTotalCents").asText());

        Map<String, Object> otherMonth = Map.of(
                "field", "PAYMENT_MONTH", "operator", "EQ", "values", List.of("2026-03"));
        assertProblem(details(session, Map.of(
                "metricId", "CONTRACT_PAID", "year", 2026, "asOf", asOf,
                "filters", List.of(otherMonth), "limit", 1, "cursor", cursor)), "METRIC_CURSOR_INVALID");
        assertProblem(details(session, Map.of(
                "metricId", "CONTRACT_PAID", "year", 2026, "asOf", "2026-02-27T16:00:00Z",
                "filters", List.of(filter), "limit", 1, "cursor", cursor)), "METRIC_CURSOR_INVALID");
    }

    private static void assertWholeQuarterlyProjects(JsonNode rows) {
        assertEquals(0, rows.size() % 4, "a quarterly project must never be split across pages");
        for (int index = 0; index < rows.size(); index += 4) {
            String subjectId = rows.get(index).path("subjectId").asText();
            assertFalse(subjectId.isBlank());
            for (int quarter = 0; quarter < 4; quarter++) {
                JsonNode row = rows.get(index + quarter);
                assertEquals(subjectId, row.path("subjectId").asText());
                assertEquals("Q" + (quarter + 1), row.path("period").asText());
            }
        }
    }

    private static long groupAmount(JsonNode rows, String group) {
        for (JsonNode row : rows) {
            if (group.equals(row.path("group").asText())) return row.path("amountCents").asLong();
        }
        throw new AssertionError("Missing aggregate row: " + group);
    }

    private static long detailTotal(JsonNode rows, String period) {
        long total = 0;
        for (JsonNode row : rows) {
            if (period.equals(row.path("period").asText())) total += row.path("amountCents").asLong();
        }
        return total;
    }

    private static long detailTotal(List<JsonNode> rows, String period) {
        long total = 0;
        for (JsonNode row : rows) {
            if (period.equals(row.path("period").asText())) total += row.path("amountCents").asLong();
        }
        return total;
    }

    private static JsonNode detailRow(JsonNode rows, String subjectLabel, String period) {
        for (JsonNode row : rows) {
            if (subjectLabel.equals(row.path("subjectLabel").asText()) && period.equals(row.path("period").asText())) return row;
        }
        throw new AssertionError("Missing detail row: " + subjectLabel + " " + period);
    }

    private ResponseEntity<JsonNode> query(SessionCookies session, Map<String, Object> body) {
        return rest.exchange(url("/api/v1/reporting/query"), HttpMethod.POST,
                new HttpEntity<>(body, session.headers()), JsonNode.class);
    }

    private ResponseEntity<JsonNode> details(SessionCookies session, Map<String, Object> body) {
        return rest.exchange(url("/api/v1/reporting/details/query"), HttpMethod.POST,
                new HttpEntity<>(body, session.headers()), JsonNode.class);
    }

    private static void assertProblem(ResponseEntity<JsonNode> response, String code) {
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(code, response.getBody().path("code").asText());
    }

    private static void assertMalformed(ResponseEntity<JsonNode> response) {
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("MALFORMED_REQUEST", response.getBody().path("code").asText());
    }

    private static JsonNode metric(JsonNode overview, String metricId) {
        for (JsonNode metric : overview.path("metrics")) {
            if (metricId.equals(metric.path("metricId").asText())) return metric;
        }
        throw new AssertionError("Metric not found: " + metricId);
    }

    private static JsonNode yearPoint(JsonNode metric, int year) {
        for (JsonNode point : metric.path("yearSeries")) {
            if (year == point.path("year").asInt()) return point;
        }
        throw new AssertionError("Year point not found: " + year);
    }

    private void seedVisibleAndHiddenFacts() {
        String visibleContract = insertContract("visible-contract", "可见合同", VISIBLE_DEPARTMENT, 10_000L, 8_000L, 2_500L);
        String hiddenContract = insertContract("hidden-contract", "隐藏合同", HIDDEN_DEPARTMENT, 90_000L, 80_000L, 25_000L);
        String visiblePaidLine = insertExecutionLine(visibleContract, "2026-02-10", 5_000L, "PAID");
        insertExecutionLine(visibleContract, null, null, "UNPAID");
        String hiddenPaidLine = insertExecutionLine(hiddenContract, "2026-02-11", 50_000L, "PAID");

        String visibleProject = insertProject("可见预算", "CAT_1_OPERATIONS", VISIBLE_DEPARTMENT, 9_000L);
        String hiddenProject = insertProject("隐藏预算", "CAT_2_PROJECT", HIDDEN_DEPARTMENT, 99_000L);
        String visibleDetail = insertMonthlyDetail(visibleProject, visibleContract);
        String hiddenDetail = insertMonthlyDetail(hiddenProject, hiddenContract);
        insertAllocation(visibleDetail, visiblePaidLine, 1_200L);
        insertAllocation(hiddenDetail, hiddenPaidLine, 12_000L);

        insertIncident("可见异常", VISIBLE_DEPARTMENT, 300L);
        insertIncident("隐藏异常", HIDDEN_DEPARTMENT, 700L);
    }

    private String insertContract(String key, String name, UUID department, long total, long payable, long accrual) {
        String id = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO contract (id, fiscal_year, contract_number_raw, contract_number_normalized, name, active,
                                      total_amount_cents, payable_amount_cents, current_year_accrual_cents, department_id,
                                      version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, ?, ?, TRUE, ?, ?, ?, ?, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, id, key, key, name, total, payable, accrual, department.toString());
        return id;
    }

    private String insertExecutionLine(String contractId, String actualDate, Long amount, String status) {
        String id = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO contract_execution_line (id, contract_id, sort_order, payment_status, actual_payment_date,
                                                     payment_amount_cents, active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, 0, ?, ?, ?, TRUE, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, id, contractId, status, actualDate, amount);
        return id;
    }

    private String insertProject(String name, String category, UUID department, long annual) {
        return insertProject(2026, name, category, department, annual);
    }

    private String insertProject(int fiscalYear, String name, String category, UUID department, long annual) {
        String id = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO budget_project (id, fiscal_year, project_name, primary_category_code, annual_expected_expenditure_cents,
                                            quarter_one_total_cents, quarter_two_total_cents, quarter_three_total_cents, quarter_four_total_cents,
                                            active, department_id, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, ?, ?, ?, 1000, 2000, 3000, 3000, TRUE, ?, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, id, fiscalYear, name, category, annual, department.toString());
        return id;
    }

    private String insertMonthlyDetail(String projectId, String contractId) {
        String id = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO budget_monthly_detail (id, fiscal_year, budget_project_id, month_code, contract_id,
                                                   active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 'MONTH_02', ?, TRUE, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, id, projectId, contractId);
        return id;
    }

    private String insertBudgetContractDetail(String projectId, String contractId, long paymentAmount) {
        String id = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO budget_contract_detail (
                    id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,
                    payment_status_code, payment_amount_cents, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 2026, ?, 'PAID', ?, TRUE, 0,
                    UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, id, projectId, contractId, paymentAmount);
        return id;
    }

    private void insertAllocation(String detailId, String executionLineId, long amount) {
        jdbcTemplate.update("""
                INSERT INTO contract_payment_allocation (id, fiscal_year, budget_monthly_detail_id, execution_line_id,
                                                        allocation_amount_cents, active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, ?, ?, TRUE, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, UUID.randomUUID().toString(), detailId, executionLineId, amount);
    }

    private void insertDetailAllocation(String detailId, String executionLineId, long amount) {
        jdbcTemplate.update("""
                INSERT INTO contract_payment_allocation (
                    id, fiscal_year, budget_contract_detail_id, execution_line_id, target_model,
                    allocation_amount_cents, active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, ?, 'CONTRACT_DETAIL', ?, TRUE, 0,
                    UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, UUID.randomUUID().toString(), detailId, executionLineId, amount);
    }

    private void insertIncident(String title, UUID department, long impact) {
        jdbcTemplate.update("""
                INSERT INTO business_incident (id, fiscal_year, title, occurred_on, type_code, severity_code, status_code,
                                               description, estimated_impact_cents, active, department_id, version,
                                               created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, '2026-02-10', 'OPERATIONAL', 'HIGH', 'PENDING', 'report fixture', ?, TRUE, ?, 0,
                        UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, UUID.randomUUID().toString(), title, impact, department.toString());
    }

    private void insertReader() {
        jdbcTemplate.update("""
                INSERT INTO iam_user (id, username, display_name, password_hash, status, created_at, updated_at)
                VALUES (?, ?, 'Reporting reader', ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, READER_ID.toString(), USERNAME, passwordEncoder.encode(PASSWORD));
        String roleId = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
                VALUES (?, 'ROLE_REPORT_READER', 'Report reader', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, roleId);
        jdbcTemplate.update("INSERT INTO user_role (user_id, role_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))", READER_ID.toString(), roleId);
        jdbcTemplate.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), READER_ID.toString(), VISIBLE_DEPARTMENT.toString());
        for (String permission : Set.of("CONTRACT_VIEW", "BUDGET_VIEW", "INCIDENT_VIEW", "OVERVIEW_VIEW")) {
            String permissionId = UUID.randomUUID().toString();
            jdbcTemplate.update("""
                    INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
                    VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                    """, permissionId, permission, permission);
            jdbcTemplate.update("INSERT INTO role_permission (role_id, permission_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
                    roleId, permissionId);
        }
    }

    private SessionCookies login() {
        SessionCookies csrf = csrf();
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/auth/login"), HttpMethod.POST,
                new HttpEntity<>(Map.of("username", USERNAME, "password", PASSWORD), csrf.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return csrf.withSession(cookie(response.getHeaders(), "SESSION"));
    }

    private SessionCookies csrf() {
        ResponseEntity<JsonNode> response = rest.getForEntity(url("/api/v1/auth/csrf"), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return new SessionCookies(cookie(response.getHeaders(), "XSRF-TOKEN"), null,
                response.getBody().path("token").asText(), response.getBody().path("headerName").asText());
    }

    private void deleteIfPresent(String table) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name = ?
                """, Integer.class, table);
        if (count != null && count > 0) jdbcTemplate.update("DELETE FROM " + table);
    }

    private String url(String path) { return "http://localhost:" + port + path; }

    private static String cookie(HttpHeaders headers, String name) {
        List<String> values = headers.get(HttpHeaders.SET_COOKIE);
        assertNotNull(values);
        return values.stream().filter(value -> value.startsWith(name + "=")).findFirst()
                .map(value -> value.substring(0, value.indexOf(';'))).orElseThrow();
    }

    record SessionCookies(String csrfCookie, String sessionCookie, String csrfToken, String csrfHeaderName) {
        HttpHeaders headers() {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("Cookie", csrfCookie + (sessionCookie == null ? "" : "; " + sessionCookie));
            headers.set(csrfHeaderName, csrfToken);
            return headers;
        }
        SessionCookies withSession(String session) { return new SessionCookies(csrfCookie, session, csrfToken, csrfHeaderName); }
    }
}
