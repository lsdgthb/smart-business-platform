package com.smartbusiness.platform.importexport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.sql.DriverManager;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.testcontainers.containers.MySQLContainer;

/** Exercises staging, rollback preflight, and confirmation against the real authenticated HTTP boundary. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(ImportExportDomainIT.TestProbeConfiguration.class)
class ImportExportDomainIT {
    private static final UUID EDITOR_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final String USERNAME = "import.editor";
    private static final String PASSWORD = "integration-only-password";

    private static final String EXTERNAL_JDBC_URL = System.getenv("IMPORT_EXPORT_TEST_JDBC_URL");
    private static final String EXTERNAL_USERNAME = System.getenv("IMPORT_EXPORT_TEST_USERNAME");
    private static final String EXTERNAL_PASSWORD = System.getenv("IMPORT_EXPORT_TEST_PASSWORD");

    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withUsername("platform_test").withPassword("platform_test_password");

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
        if ((EXTERNAL_JDBC_URL == null || EXTERNAL_JDBC_URL.isBlank()) && MYSQL.isRunning()) MYSQL.stop();
    }

    private static void assertExternalSchemaIsEmpty() {
        try (var connection = DriverManager.getConnection(EXTERNAL_JDBC_URL, EXTERNAL_USERNAME, EXTERNAL_PASSWORD);
             var statement = connection.createStatement();
             var result = statement.executeQuery(
                     "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()")) {
            result.next();
            if (result.getInt(1) != 0) throw new IllegalStateException("External import/export test schema must be empty");
        } catch (java.sql.SQLException exception) {
            throw new IllegalStateException("Cannot verify external import/export test schema", exception);
        }
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordEncoder passwords;
    @Autowired private TestRestTemplate rest;
    @Autowired private BlockingImportValidationLockProbe validationLockProbe;
    @LocalServerPort private int port;

    @BeforeEach
    void setUp() {
        for (String table : List.of("import_validation_error", "import_staging_row", "import_job", "contract_payment_allocation",
                "budget_contract_detail",
                "budget_monthly_detail", "budget_project", "contract_execution_line", "contract", "idempotency_record", "audit_event",
                "role_permission", "user_role", "user_data_scope", "iam_permission", "iam_role", "iam_user")) deleteIfPresent(table);
        jdbc.update("UPDATE fiscal_year SET status = 'OPEN', version = 0 WHERE fiscal_year = 2026");
        validationLockProbe.reset();
        insertUser();
    }

    @Test
    void rejectsBudgetPrecisionOverflowDuringPreflightWithoutWritingBusinessTables() {
        Session session = editableSession();
        JsonNode job = upload(session, ImportTemplate.Module.BUDGET, List.of(budget("精度越界", "1.0000001", null)));

        JsonNode validated = validate(session, job.path("id").asText());

        assertEquals("INVALID", validated.path("status").asText());
        assertEquals("MONEY_PRECISION_OR_FORMAT_INVALID", validated.path("errors").get(0).path("code").asText());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM budget_project", Integer.class));

        ResponseEntity<String> report = rest.exchange(url("/api/v1/import-jobs/" + job.path("id").asText() + "/errors"),
                HttpMethod.GET, new HttpEntity<>(session.headers()), String.class);
        assertEquals(HttpStatus.OK, report.getStatusCode());
        assertTrue(report.getBody().contains("行号,字段,问题说明"));
        assertTrue(report.getBody().contains("本年度预计支出（万元）"));
        assertFalse(report.getBody().contains("MONEY_PRECISION_OR_FORMAT_INVALID"));
    }

    @Test
    void defaultTemplatesAreChineseEntrySheetsAndExplicitVersionsKeepTheEnvelope() throws Exception {
        Session session = editableSession();

        ResponseEntity<byte[]> current = rest.exchange(url("/api/v1/import-export/templates/BUDGET"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);
        ResponseEntity<byte[]> legacy = rest.exchange(url("/api/v1/import-export/templates/BUDGET?version=2"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);
        ResponseEntity<byte[]> contract = rest.exchange(url("/api/v1/import-export/templates/CONTRACT"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);
        ResponseEntity<byte[]> v3 = rest.exchange(url("/api/v1/import-export/templates/BUDGET?version=3"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);

        assertEquals(HttpStatus.OK, current.getStatusCode());
        assertEquals(HttpStatus.OK, legacy.getStatusCode());
        assertEquals(HttpStatus.OK, contract.getStatusCode());
        // 显式版本仍是带信封的英文字段名工作簿。
        assertEquals(List.of(), new XlsxCodec().read(new java.io.ByteArrayInputStream(legacy.getBody()), ImportTemplate.budgetV2()));
        assertEquals(List.of(), new XlsxCodec().read(new java.io.ByteArrayInputStream(v3.getBody()), ImportTemplate.budgetV3()));
        // 默认下载改成与页面同表头的中文录入模板，填完由 V4 布局解析导回。
        try (XSSFWorkbook workbook = new XSSFWorkbook(new java.io.ByteArrayInputStream(current.getBody()))) {
            assertEquals(BusinessImportLayout.budget().headers(), readHeader(workbook, "年度预算表"));
            assertEquals(SheetVisibility.HIDDEN, workbook.getSheetVisibility(workbook.getSheetIndex("Options")));
        }
        try (XSSFWorkbook workbook = new XSSFWorkbook(new java.io.ByteArrayInputStream(contract.getBody()))) {
            assertEquals(BusinessImportLayout.contract().headers(), readHeader(workbook, "合同履约表"));
        }
    }

    private static List<String> readHeader(XSSFWorkbook workbook, String sheetName) {
        List<String> headers = new ArrayList<>();
        workbook.getSheet(sheetName).getRow(0).forEach(cell -> headers.add(cell.getStringCellValue()));
        return headers;
    }

    @Test
    void importsAndRoundTripsV3CrossYearBudgetDetailsWithoutLosingFinancialFactsOrIdentity() throws Exception {
        Session session = editableSession();
        String contractId = insertContract(2025, "IMP-V3-CROSS-YEAR");
        JsonNode job = upload(session, ImportTemplate.Module.BUDGET,
                ImportTemplate.budgetV3(), List.of(budgetV3("跨年预算 V3", contractId, "100000.01", "5000.00")));

        JsonNode validated = validate(session, job.path("id").asText());
        assertEquals("VALIDATED", validated.path("status").asText(), () -> "V3 validation: " + validated);
        assertEquals("CONFIRMED", confirm(session, job.path("id").asText(), "confirm-v3-cross-year").path("status").asText());
        String projectId = jdbc.queryForObject("SELECT id FROM budget_project WHERE project_name = '跨年预算 V3'", String.class);
        String detailId = jdbc.queryForObject("SELECT id FROM budget_contract_detail WHERE budget_project_id = ?", String.class, projectId);
        assertEquals(10_000_001L, jdbc.queryForObject("SELECT payment_amount_cents FROM budget_contract_detail WHERE id = ?", Long.class, detailId));
        assertEquals(500_000L, jdbc.queryForObject("SELECT write_off_amount_cents FROM budget_contract_detail WHERE id = ?", Long.class, detailId));
        assertEquals("2025-05-06", jdbc.queryForObject("SELECT CAST(payment_date AS CHAR) FROM budget_contract_detail WHERE id = ?", String.class, detailId));
        assertEquals("PAID", jdbc.queryForObject("SELECT payment_status_code FROM budget_contract_detail WHERE id = ?", String.class, detailId));
        assertEquals("首期跨年支付", jdbc.queryForObject("SELECT execution_remarks FROM budget_contract_detail WHERE id = ?", String.class, detailId));
        assertEquals("数据组", jdbc.queryForObject("SELECT business_group_name FROM budget_project WHERE id = ?", String.class, projectId));
        assertEquals("张三", jdbc.queryForObject("SELECT owner_name FROM budget_project WHERE id = ?", String.class, projectId));

        ResponseEntity<byte[]> exported = rest.exchange(url("/api/v1/import-export/budget-years/2026/export"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);
        assertEquals(HttpStatus.OK, exported.getStatusCode());
        List<List<String>> rows = new XlsxCodec().read(new java.io.ByteArrayInputStream(exported.getBody()), ImportTemplate.budgetV3());
        assertEquals(1, rows.size());
        Map<String, String> exportedRow = rowMap(ImportTemplate.budgetV3(), rows.getFirst());
        assertEquals("2025", exportedRow.get("contractFiscalYear"));
        assertEquals("100000.01", exportedRow.get("paymentAmount"));
        assertEquals("5000", exportedRow.get("writeOffAmount"));
        assertEquals("数据组", exportedRow.get("businessGroupName"));
        assertEquals("张三", exportedRow.get("ownerName"));
        assertEquals(projectId, exportedRow.get("sourceId"));
        assertEquals("0", exportedRow.get("sourceVersion"));
        assertEquals(detailId, exportedRow.get("contractDetailSourceId"));
        assertEquals("0", exportedRow.get("contractDetailSourceVersion"));
        try (XSSFWorkbook workbook = new XSSFWorkbook(new java.io.ByteArrayInputStream(exported.getBody()))) {
            var dataRow = workbook.getSheetAt(0).getRow(3);
            int rootVersionColumn = ImportTemplate.budgetV3().columns().indexOf("sourceVersion");
            int childVersionColumn = ImportTemplate.budgetV3().columns().indexOf("contractDetailSourceVersion");
            assertEquals(CellType.STRING, dataRow.getCell(rootVersionColumn).getCellType());
            assertEquals(CellType.STRING, dataRow.getCell(childVersionColumn).getCellType());
            assertEquals("0", dataRow.getCell(rootVersionColumn).getStringCellValue());
            assertEquals("0", dataRow.getCell(childVersionColumn).getStringCellValue());
        }

        JsonNode roundTrip = uploadWorkbook(session, ImportTemplate.Module.BUDGET, exported.getBody());
        assertEquals("VALIDATED", validate(session, roundTrip.path("id").asText()).path("status").asText());
        assertEquals("CONFIRMED", confirm(session, roundTrip.path("id").asText(), "confirm-v3-roundtrip").path("status").asText());
        assertEquals(1L, jdbc.queryForObject("SELECT version FROM budget_project WHERE id = ?", Long.class, projectId));
        assertEquals(1L, jdbc.queryForObject("SELECT version FROM budget_contract_detail WHERE id = ?", Long.class, detailId));
    }

    @Test
    void rejectsV2UpdatesOfDetailProjectsWithoutChangingTheirFinancialFacts() {
        Session session = editableSession();
        String projectId = insertBudgetProject("V2 不得覆盖 DETAIL", UUID.fromString("11111111-1111-1111-1111-111111111111"));
        jdbc.update("UPDATE budget_project SET model_version = 'DETAIL', annual_expected_expenditure_cents = 7654321 WHERE id = ?", projectId);
        List<String> row = new ArrayList<>(budget("V2 不得覆盖 DETAIL", "99", null));
        row.set(3, "2026-01-01");
        row.set(4, "2026-12-31");
        row.set(22, "11111111-1111-1111-1111-111111111111");
        row.set(25, projectId);
        row.set(26, "0");

        JsonNode job = upload(session, ImportTemplate.Module.BUDGET, ImportTemplate.budgetV2(), List.of(row));
        JsonNode validated = validate(session, job.path("id").asText());

        assertEquals("INVALID", validated.path("status").asText());
        assertEquals("BUDGET_MODEL_VERSION_MISMATCH", validated.path("errors").get(0).path("code").asText());
        assertEquals(7_654_321L, jdbc.queryForObject("SELECT annual_expected_expenditure_cents FROM budget_project WHERE id = ?", Long.class, projectId));
        assertEquals(0L, jdbc.queryForObject("SELECT version FROM budget_project WHERE id = ?", Long.class, projectId));
    }

    @Test
    void v3BudgetExportExcludesLegacyProjectsSoItsOwnWorkbookRemainsReimportable() {
        Session session = editableSession();
        insertBudgetProject("仅旧月份模型", UUID.fromString("11111111-1111-1111-1111-111111111111"));

        ResponseEntity<byte[]> exported = rest.exchange(url("/api/v1/import-export/budget-years/2026/export"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);

        assertEquals(HttpStatus.OK, exported.getStatusCode());
        assertEquals(List.of(), new XlsxCodec().read(
                new java.io.ByteArrayInputStream(exported.getBody()), ImportTemplate.budgetV3()));
    }

    @Test
    void blocksThePendingWriteOffOverPaymentRuleWithoutAnyPartialBusinessWrite() {
        Session session = editableSession();
        String contractId = insertContract(2025, "IMP-V3-WRITE-OFF-PENDING");
        JsonNode job = upload(session, ImportTemplate.Module.BUDGET, ImportTemplate.budgetV3(), List.of(
                budgetV3("合法同行也必须回滚", contractId, "80.00", "10.00"),
                budgetV3("核销超过本行支付", contractId, "60.00", "80.00")));

        JsonNode validated = validate(session, job.path("id").asText());

        assertEquals("INVALID", validated.path("status").asText());
        assertTrue(java.util.stream.StreamSupport.stream(validated.path("errors").spliterator(), false)
                .anyMatch(error -> "BUDGET_WRITE_OFF_RULE_PENDING".equals(error.path("code").asText())));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM budget_project", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM budget_contract_detail", Integer.class));
        HttpHeaders headers = session.headers();
        headers.set("Idempotency-Key", "confirm-pending-write-off");
        ResponseEntity<JsonNode> confirmation = rest.exchange(url("/api/v1/import-jobs/" + job.path("id").asText() + "/confirm"),
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
        assertEquals(HttpStatus.CONFLICT, confirmation.getStatusCode());
        assertEquals("IMPORT_NOT_VALIDATED", confirmation.getBody().path("code").asText());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM budget_project", Integer.class));
    }

    @Test
    void rejectsPreparedBudgetBatchOverTheSharedEditableCellLimit() {
        Session session = editableSession();
        String contractId = insertContract(2026, "IMPORT-CELL-LIMIT-OVER");
        List<List<String>> rows = sourceBudgetRows(100, ignored -> 12, contractId);
        assertEquals(1_200, rows.size());
        JsonNode job = upload(session, ImportTemplate.Module.BUDGET, rows);

        JsonNode validated = validate(session, job.path("id").asText());

        assertEquals("INVALID", validated.path("status").asText());
        assertEquals(0, validated.path("validRowCount").asInt());
        assertEquals("BATCH_MUTATION_LIMIT_EXCEEDED", validated.path("errors").get(0).path("code").asText());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM budget_monthly_detail", Integer.class));
        HttpHeaders headers = session.headers();
        headers.set("Idempotency-Key", "confirm-over-import-cell-limit");
        ResponseEntity<JsonNode> confirmation = rest.exchange(url("/api/v1/import-jobs/" + job.path("id").asText() + "/confirm"),
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
        assertEquals(HttpStatus.CONFLICT, confirmation.getStatusCode());
        assertEquals("IMPORT_NOT_VALIDATED", confirmation.getBody().path("code").asText());
    }

    @Test
    void confirmsPreparedBudgetBatchAtTheSharedEditableCellLimit() {
        Session session = editableSession();
        String contractId = insertContract(2026, "IMPORT-CELL-LIMIT-EXACT");
        List<List<String>> rows = sourceBudgetRows(100, root -> root < 75 ? 8 : 7, contractId);
        assertEquals(775, rows.size());
        JsonNode job = upload(session, ImportTemplate.Module.BUDGET, rows);

        JsonNode validated = validate(session, job.path("id").asText());

        assertEquals("VALIDATED", validated.path("status").asText());
        assertEquals(100, validated.path("validRowCount").asInt());
        assertEquals("CONFIRMED", confirm(session, job.path("id").asText(), "confirm-exact-import-cell-limit").path("status").asText());
        assertEquals(100, jdbc.queryForObject("SELECT COUNT(*) FROM budget_project", Integer.class));
        assertEquals(775, jdbc.queryForObject("SELECT COUNT(*) FROM budget_monthly_detail", Integer.class));
    }

    @Test
    void reportsUnknownDictionaryDuplicateNumberAndUnavailableCrossYearContractWithoutWrites() {
        Session session = editableSession();
        JsonNode dictionaryJob = upload(session, ImportTemplate.Module.CONTRACT, List.of(contract("IMP-001", "未知字典", "NOT_A_DICTIONARY")));
        assertEquals("INVALID", validate(session, dictionaryJob.path("id").asText()).path("status").asText());

        JsonNode duplicateJob = upload(session, ImportTemplate.Module.CONTRACT, List.of(contract("IMP-002", "甲", null), contract(" imp-002 ", "乙", null)));
        JsonNode duplicate = validate(session, duplicateJob.path("id").asText());
        assertEquals("INVALID", duplicate.path("status").asText());
        assertEquals(2, duplicate.path("rowCount").asInt());
        assertEquals(0, duplicate.path("validRowCount").asInt());
        assertEquals("DUPLICATE_CONTRACT_IN_BATCH", duplicate.path("errors").get(0).path("code").asText());

        String crossYearContract = insertContract(2027, "IMP-2027");
        JsonNode unavailableJob = upload(session, ImportTemplate.Module.BUDGET, List.of(budget("跨年合同", "1", crossYearContract)));
        JsonNode unavailable = validate(session, unavailableJob.path("id").asText());
        assertEquals("INVALID", unavailable.path("status").asText());
        assertEquals("BUDGET_CONTRACT_UNAVAILABLE", unavailable.path("errors").get(0).path("code").asText());

        String inactiveContract = insertContract(2026, "IMP-INACTIVE");
        jdbc.update("UPDATE contract SET active = FALSE WHERE id = ?", inactiveContract);
        JsonNode inactiveJob = upload(session, ImportTemplate.Module.BUDGET, List.of(budget("停用合同", "1", inactiveContract)));
        JsonNode inactive = validate(session, inactiveJob.path("id").asText());
        assertEquals("INVALID", inactive.path("status").asText());
        assertEquals("BUDGET_CONTRACT_UNAVAILABLE", inactive.path("errors").get(0).path("code").asText());

        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM contract WHERE contract_number_normalized LIKE 'IMP-%' AND fiscal_year = 2026", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM budget_project", Integer.class));
    }

    @Test
    void exportsOnlyRowsInDataScopeAndEscapesSpreadsheetFormulaText() {
        UUID allowedDepartment = UUID.fromString("11111111-1111-1111-1111-111111111111");
        insertBudgetProject("=visible", allowedDepartment);
        insertBudgetProject("=hidden", UUID.fromString("22222222-2222-2222-2222-222222222222"));
        jdbc.update("DELETE FROM user_data_scope WHERE user_id = ?", EDITOR_ID.toString());
        jdbc.update("INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at) VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))",
                UUID.randomUUID().toString(), EDITOR_ID.toString(), allowedDepartment.toString());
        Session session = login();

        ResponseEntity<byte[]> response = rest.exchange(url("/api/v1/import-export/budget-years/2026/export?version=2"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);
        List<List<String>> rows = new XlsxCodec().read(new java.io.ByteArrayInputStream(response.getBody()), ImportTemplate.budgetV2());

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(1, rows.size());
        assertEquals("'=visible", rows.getFirst().getFirst());
    }

    @Test
    void exportsCanBeReimportedAsControlledContractUpdates() {
        Session session = editableSession();
        String id = insertContract(2026, "IMP-ROUNDTRIP-CONTRACT");

        ResponseEntity<byte[]> exported = rest.exchange(url("/api/v1/import-export/contract-years/2026/export"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);
        assertEquals(HttpStatus.OK, exported.getStatusCode());
        JsonNode job = uploadWorkbook(session, ImportTemplate.Module.CONTRACT, exported.getBody());
        JsonNode validated = validate(session, job.path("id").asText());

        assertEquals("VALIDATED", validated.path("status").asText());
        assertEquals("CONFIRMED", confirm(session, job.path("id").asText(), "confirm-roundtrip-contract").path("status").asText());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM contract WHERE id = ?", Integer.class, id));
        assertEquals(1L, jdbc.queryForObject("SELECT version FROM contract WHERE id = ?", Long.class, id));
    }

    @Test
    void importsAndRoundTripsContractV3ClausesWithoutLosingFinancialFactsOrIdentity() {
        Session session = editableSession();
        ImportTemplate template = ImportTemplate.contractV3();
        List<List<String>> sourceRows = List.of(
                contractV3(template, "IMP-V3-CLAUSES", "三期条款合同", 0, "第一期", "100000.01", "PAID", "2026-03-01"),
                contractV3(template, "IMP-V3-CLAUSES", "三期条款合同", 1, "第二期", "245000.25", "ACCRUED", ""),
                contractV3(template, "IMP-V3-CLAUSES", "三期条款合同", 2, "第三期", "330000.03", "NOT_REQUIRED", ""));

        JsonNode job = upload(session, ImportTemplate.Module.CONTRACT, template, sourceRows);
        JsonNode validated = validate(session, job.path("id").asText());
        assertEquals("VALIDATED", validated.path("status").asText(), () -> "V3 contract validation: " + validated);
        assertEquals("CONFIRMED", confirm(session, job.path("id").asText(), "confirm-contract-v3").path("status").asText());

        String contractId = jdbc.queryForObject(
                "SELECT id FROM contract WHERE contract_number_normalized = 'IMP-V3-CLAUSES'", String.class);
        assertEquals(3, jdbc.queryForObject(
                "SELECT COUNT(*) FROM contract_execution_line WHERE contract_id = ? AND active = TRUE", Integer.class, contractId));
        assertEquals(List.of(10_000_001L, 24_500_025L, 33_000_003L), jdbc.queryForList("""
                SELECT payable_amount_cents
                FROM contract_execution_line
                WHERE contract_id = ? AND active = TRUE
                ORDER BY sort_order, id
                """, Long.class, contractId));

        ResponseEntity<byte[]> exported = rest.exchange(url("/api/v1/import-export/contract-years/2026/export"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);
        assertEquals(HttpStatus.OK, exported.getStatusCode());
        List<List<String>> exportedRows = new XlsxCodec().read(
                new java.io.ByteArrayInputStream(exported.getBody()), ImportTemplate.contractV3());
        assertEquals(3, exportedRows.size());
        Map<String, String> second = rowMap(template, exportedRows.get(1));
        assertEquals("第二期", second.get("clauseText"));
        assertEquals("245000.25", second.get("clausePayableAmount"));
        assertFalse(second.get("executionLineSourceId").isBlank());
        assertEquals("0", second.get("executionLineSourceVersion"));
        assertEquals(contractId, second.get("sourceId"));
        assertEquals("0", second.get("sourceVersion"));

        JsonNode replayJob = uploadWorkbook(session, ImportTemplate.Module.CONTRACT, exported.getBody());
        JsonNode replayValidated = validate(session, replayJob.path("id").asText());
        assertEquals("VALIDATED", replayValidated.path("status").asText(), () -> "V3 reimport validation: " + replayValidated);
        assertEquals("CONFIRMED", confirm(session, replayJob.path("id").asText(), "confirm-contract-v3-reimport").path("status").asText());
        assertEquals(1L, jdbc.queryForObject("SELECT version FROM contract WHERE id = ?", Long.class, contractId));
        assertEquals(3, jdbc.queryForObject(
                "SELECT COUNT(*) FROM contract_execution_line WHERE contract_id = ? AND version = 1", Integer.class, contractId));
    }

    @Test
    void contractV3RoundTripPreservesLegacyRootAndActualPaymentFacts() {
        Session session = editableSession();
        String contractId = insertContract(2026, "IMP-V3-LEGACY-FACTS");
        String lineId = UUID.randomUUID().toString();
        jdbc.update("""
                UPDATE contract
                SET payable_amount_cents = 550001, accrual_status_code = 'ACCRUED', current_year_accrual_cents = 330003
                WHERE id = ?
                """, contractId);
        jdbc.update("""
                INSERT INTO contract_execution_line (
                    id, contract_id, sort_order, payment_status, actual_payment_date, payment_amount_cents,
                    tax_included_amount_cents, tax_excluded_amount_cents, input_tax_amount_cents, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, 0, 'PAID', '2026-04-05', 8000, 10000, 9000, 1000, TRUE, 0,
                    UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, lineId, contractId);

        ResponseEntity<byte[]> exported = rest.exchange(url("/api/v1/import-export/contract-years/2026/export"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);
        JsonNode job = uploadWorkbook(session, ImportTemplate.Module.CONTRACT, exported.getBody());
        JsonNode validated = validate(session, job.path("id").asText());
        assertEquals("VALIDATED", validated.path("status").asText(), () -> "legacy V3 validation: " + validated);
        assertEquals("CONFIRMED", confirm(session, job.path("id").asText(), "confirm-contract-v3-legacy").path("status").asText());

        assertEquals(550_001L, jdbc.queryForObject("SELECT payable_amount_cents FROM contract WHERE id = ?", Long.class, contractId));
        assertEquals(330_003L, jdbc.queryForObject("SELECT current_year_accrual_cents FROM contract WHERE id = ?", Long.class, contractId));
        assertEquals(8_000L, jdbc.queryForObject("SELECT payment_amount_cents FROM contract_execution_line WHERE id = ?", Long.class, lineId));
        assertEquals(1_000L, jdbc.queryForObject("SELECT input_tax_amount_cents FROM contract_execution_line WHERE id = ?", Long.class, lineId));
    }

    @Test
    void businessReadingExportsUseChineseHeadersAndCannotBeUploadedForImport() throws Exception {
        Session session = editableSession();
        String readableContract = insertContract(2026, "IMP-READABLE-CONTRACT");
        jdbc.update("""
                UPDATE contract SET counterparty = '厂商甲', vendor_group_name = '集团甲', project_owner_name = '项目负责人甲',
                    signed_date = '2026-01-02', total_amount_cents = 67500029, expiration_date = '2027-12-31',
                    handler_name = '经办人甲', signatory_name = '签署人甲', archive_status_code = 'ARCHIVED',
                    contract_status_code = 'OPEN', original_copy_count = 2, exposure_code = 'YES',
                    exposure_amount_cents = 5000000, executed_exposure_amount_cents = 1250000,
                    request_department_id = '11111111-1111-1111-1111-111111111111',
                    cost_department_id = '22222222-2222-2222-2222-222222222222', remarks = '合同备注',
                    procurement_major_code = 'IT_INFRASTRUCTURE', procurement_minor_code = 'SECURITY_SERVICE',
                    procurement_five_code = 'INFORMATION_SECURITY', tb1_code = 'SOFTWARE_PURCHASE',
                    tb2_code = 'SECURITY_SERVICE', tb3_code = 'INFORMATION_SECURITY_EXPENSE'
                WHERE id = ?
                """, readableContract);
        for (int order = 0; order < 2; order++) {
            jdbc.update("""
                    INSERT INTO contract_execution_line (
                        id, contract_id, sort_order, payment_status, actual_payment_date, payment_amount_cents,
                        tax_included_amount_cents, tax_excluded_amount_cents, input_tax_amount_cents, active, version,
                        payment_clause_text, payable_amount_cents, accrual_status_code, accrual_date,
                        accrual_amount_cents, clause_payment_status, clause_payment_date,
                        created_at, created_by, updated_at, updated_by)
                    VALUES (?, ?, ?, 'PAID', ?, ?, ?, ?, ?, TRUE, 0, ?, ?, 'ACCRUED', ?, ?, 'PAID', ?,
                        UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                    """, UUID.randomUUID().toString(), readableContract, order,
                    order == 0 ? "2026-03-01" : "2026-06-01", order == 0 ? 10_000_001L : 24_500_025L,
                    order == 0 ? 10_000_001L : 24_500_025L, order == 0 ? 9_000_000L : 22_000_000L,
                    order == 0 ? 1_000_001L : 2_500_025L, order == 0 ? "第一期" : "第二期",
                    order == 0 ? 10_000_001L : 24_500_025L, order == 0 ? "2026-02-20" : "2026-05-20",
                    order == 0 ? 8_000_000L : 20_000_000L, order == 0 ? "2026-03-01" : "2026-06-01");
        }
        insertBudgetProject("业务阅读预算", UUID.fromString("11111111-1111-1111-1111-111111111111"));

        ResponseEntity<byte[]> contract = rest.exchange(url("/api/v1/business-exports/contract-years/2026"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);
        ResponseEntity<byte[]> budget = rest.exchange(url("/api/v1/business-exports/budget-years/2026"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);

        assertEquals(HttpStatus.OK, contract.getStatusCode());
        assertEquals(HttpStatus.OK, budget.getStatusCode());
        try (XSSFWorkbook workbook = new XSSFWorkbook(new java.io.ByteArrayInputStream(contract.getBody()))) {
            assertEquals("合同履约表", workbook.getSheetAt(0).getSheetName());
            var sheet = workbook.getSheetAt(0);
            List<String> expectedHeaders = List.of(
                    "序号", "合同编号", "合同名称", "合同年度", "厂商", "最新厂商名称/集团名称/简称", "项目负责人",
                    "签署日期", "合同总价款", "支付条款", "应付金额", "已计提状态", "计提时间", "计提金额（含税）",
                    "计提税额", "计提金额（不含税）", "支付状态", "支付日期", "支付金额（含税）", "支付税额", "支付金额（不含税）",
                    "合同到期时间", "经办人", "合同签署人", "是否自动续签", "归档状态", "合同状态", "原件份数",
                    "是否敞口", "敞口金额", "累计执行敞口金额", "请购部门", "费用归口部门", "备注", "领域分类", "信息科技投入");
            List<String> actualHeaders = new ArrayList<>();
            sheet.getRow(0).forEach(cell -> actualHeaders.add(cell.getStringCellValue()));
            assertEquals(expectedHeaders, actualHeaders, "导出表头需与页面合同表一致");
            assertFalse(actualHeaders.contains("大类"), "已下线的采购分类列不应再出现在导出表头");
            assertFalse(actualHeaders.contains("T-B-1（1）"));
            assertEquals(3, sheet.getPhysicalNumberOfRows(), "两条支付条款应各占一行");
            var first = sheet.getRow(1);
            assertEquals(1.0, first.getCell(0).getNumericCellValue());
            assertEquals("IMP-READABLE-CONTRACT", first.getCell(1).getStringCellValue());
            assertEquals(2026.0, first.getCell(3).getNumericCellValue());
            assertEquals(675000.29, first.getCell(8).getNumericCellValue());
            assertEquals("已计提", first.getCell(11).getStringCellValue());
            assertEquals(80000.0, first.getCell(13).getNumericCellValue());
            assertEquals(CellType.FORMULA, first.getCell(15).getCellType(), "计提金额（不含税）应为可重算公式");
            assertEquals("IF(ISNUMBER(N2),MAX(0,N2-O2),\"\")", first.getCell(15).getCellFormula());
            assertEquals(100000.01, first.getCell(18).getNumericCellValue());
            assertEquals(10000.01, first.getCell(19).getNumericCellValue());
            assertEquals("IF(ISNUMBER(S2),MAX(0,S2-T2),\"\")", first.getCell(20).getCellFormula());
            // 无数据的空行同样预铺公式，导出文件可直接当录入模板使用。
            var scaffold = sheet.getRow(9);
            assertEquals("IF(ISNUMBER(N10),MAX(0,N10-O10),\"\")", scaffold.getCell(15).getCellFormula());
            assertEquals("IF(ISNUMBER(S10),MAX(0,S10-T10),\"\")", scaffold.getCell(20).getCellFormula());
            assertEquals("已归档", first.getCell(25).getStringCellValue());
            assertEquals("未结项", first.getCell(26).getStringCellValue());
            assertEquals(2.0, first.getCell(27).getNumericCellValue());
            assertEquals("是", first.getCell(28).getStringCellValue());
            assertFalse(sheet.getDataValidations().isEmpty(), "下拉列需要带上 Excel 数据验证");
            var options = workbook.getSheet("Options");
            assertTrue(options != null && options.getPhysicalNumberOfRows() > 0, "下拉选项应写入隐藏工作表");
            assertEquals(SheetVisibility.HIDDEN, workbook.getSheetVisibility(workbook.getSheetIndex("Options")),
                    "下拉选项工作表应隐藏");
        }
        try (XSSFWorkbook workbook = new XSSFWorkbook(new java.io.ByteArrayInputStream(budget.getBody()))) {
            var sheet = workbook.getSheetAt(0);
            assertEquals("年度预算表", sheet.getSheetName());
            assertEquals("行序号", sheet.getRow(0).getCell(0).getStringCellValue());
            assertEquals("项目/事项名称", sheet.getRow(0).getCell(4).getStringCellValue());
            assertEquals("业务阅读预算", sheet.getRow(1).getCell(4).getStringCellValue());
            assertEquals("IF(COUNT(O2:R2)=0,\"\",SUM(O2:R2))", sheet.getRow(1).getCell(13).getCellFormula(),
                    "本年度预计支出应等于四个季度之和");
            assertEquals("IF(ISNUMBER(AC2),MAX(0,AC2-AD2),\"\")", sheet.getRow(1).getCell(30).getCellFormula(),
                    "支付金额（不含税）= 含税 − 税额");
            assertEquals("IF(ISNUMBER(AC2),AC2-AF2,\"\")", sheet.getRow(1).getCell(33).getCellFormula(),
                    "纳入当年预算金额 = 含税 − 核销");
            assertTrue(sheet.getDataValidations().size() >= 4, "预算下拉列需要带上数据验证");
            assertEquals("IF(COUNT(O21:R21)=0,\"\",SUM(O21:R21))", sheet.getRow(20).getCell(13).getCellFormula(),
                    "空行也应带上下拉与公式");
        }

        JsonNode rejected = uploadWorkbook(session, ImportTemplate.Module.CONTRACT, contract.getBody());
        assertEquals("INVALID", rejected.path("status").asText());
        assertEquals("TEMPLATE_METADATA_MISMATCH", rejected.path("errorSummary").asText());
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM contract WHERE contract_number_normalized = 'IMP-READABLE-CONTRACT'", Integer.class));
    }

    @Test
    void exportsCanBeReimportedAsControlledBudgetUpdatesWithMonthlyDetails() {
        Session session = editableSession();
        String firstContract = insertContract(2026, "IMP-ROUNDTRIP-BUDGET-1");
        String secondContract = insertContract(2026, "IMP-ROUNDTRIP-BUDGET-2");
        String project = insertBudgetProject("回导预算", UUID.fromString("11111111-1111-1111-1111-111111111111"));
        insertBudgetMonthlyDetail(project, firstContract, "MONTH_01");
        insertBudgetMonthlyDetail(project, secondContract, "MONTH_02");

        ResponseEntity<byte[]> exported = rest.exchange(url("/api/v1/import-export/budget-years/2026/export?version=2"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);
        assertEquals(HttpStatus.OK, exported.getStatusCode());
        List<List<String>> rows = new XlsxCodec().read(new java.io.ByteArrayInputStream(exported.getBody()), ImportTemplate.budgetV2());
        assertEquals(2, rows.size());
        assertEquals("2026-01-01", rows.getFirst().get(ImportTemplate.budgetV2().columns().indexOf("projectStartDate")));

        JsonNode job = uploadWorkbook(session, ImportTemplate.Module.BUDGET, exported.getBody());
        JsonNode validated = validate(session, job.path("id").asText());
        assertEquals("VALIDATED", validated.path("status").asText(), () -> "V2 round-trip validation: " + validated);
        assertEquals("CONFIRMED", confirm(session, job.path("id").asText(), "confirm-roundtrip-budget").path("status").asText());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM budget_project WHERE id = ?", Integer.class, project));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM budget_monthly_detail WHERE budget_project_id = ?", Integer.class, project));
        assertEquals(1L, jdbc.queryForObject("SELECT version FROM budget_project WHERE id = ?", Long.class, project));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM budget_monthly_detail WHERE budget_project_id = ? AND version = 1", Integer.class, project));
        assertEquals(123_456L, jdbc.queryForObject("SELECT planned_amount_cents FROM budget_monthly_detail WHERE budget_project_id = ? AND month_code = 'MONTH_01'", Long.class, project));
        assertEquals(789_012L, jdbc.queryForObject("SELECT planned_amount_cents FROM budget_monthly_detail WHERE budget_project_id = ? AND month_code = 'MONTH_02'", Long.class, project));
    }

    @Test
    void rejectsControlledReimportWithAnOldSourceVersion() {
        Session session = editableSession();
        String id = insertContract(2026, "IMP-STALE-SOURCE");
        byte[] exported = rest.exchange(url("/api/v1/import-export/contract-years/2026/export"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class).getBody();
        byte[] stale = replaceFirstExportedValue(ImportTemplate.contract(), exported, "sourceVersion", "99");

        JsonNode job = uploadWorkbook(session, ImportTemplate.Module.CONTRACT, stale);
        assertEquals("INVALID", validate(session, job.path("id").asText()).path("status").asText());
        assertEquals(0L, jdbc.queryForObject("SELECT version FROM contract WHERE id = ?", Long.class, id));
    }

    @Test
    void rejectsControlledReimportWhoseSourceBelongsToAnotherYear() {
        Session session = editableSession();
        insertContract(2027, "IMP-CROSS-YEAR-SOURCE");
        byte[] exported = rest.exchange(url("/api/v1/import-export/contract-years/2027/export"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class).getBody();

        JsonNode job = uploadWorkbook(session, ImportTemplate.Module.CONTRACT, 2026, exported);
        assertEquals("INVALID", validate(session, job.path("id").asText()).path("status").asText());
    }

    @Test
    void rejectsControlledReimportWhoseSourceIsOutsideCurrentDataScope() {
        Session session = editableSession();
        String id = insertContract(2026, "IMP-OUTSIDE-SOURCE");
        UUID sourceDepartment = UUID.fromString("33333333-3333-3333-3333-333333333333");
        jdbc.update("UPDATE contract SET department_id = ? WHERE id = ?", sourceDepartment.toString(), id);
        byte[] exported = rest.exchange(url("/api/v1/import-export/contract-years/2026/export"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class).getBody();
        jdbc.update("DELETE FROM user_data_scope WHERE user_id = ?", EDITOR_ID.toString());
        jdbc.update("INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at) VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))",
                UUID.randomUUID().toString(), EDITOR_ID.toString(), "44444444-4444-4444-4444-444444444444");
        session = editableSession();

        JsonNode job = uploadWorkbook(session, ImportTemplate.Module.CONTRACT, exported);
        assertEquals("INVALID", validate(session, job.path("id").asText()).path("status").asText());
    }

    @Test
    void rejectsExportWithoutTheModuleViewPermission() {
        String username = "import.no-view";
        insertUser(UUID.fromString("66666666-6666-6666-6666-666666666666"), username, Set.of());
        Session session = login(username, PASSWORD);

        ResponseEntity<byte[]> response = rest.exchange(url("/api/v1/import-export/budget-years/2026/export"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), byte[].class);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }

    @Test
    void confirmsOnceAndReplaysSameConfirmationKeyWithoutDuplicatingBusinessRows() {
        Session session = editableSession();
        JsonNode job = upload(session, ImportTemplate.Module.CONTRACT, List.of(contract("IMP-003", "可确认合同", null)));
        assertEquals("VALIDATED", validate(session, job.path("id").asText()).path("status").asText());

        JsonNode first = confirm(session, job.path("id").asText(), "confirm-import-003");
        JsonNode replay = confirm(session, job.path("id").asText(), "confirm-import-003");

        assertEquals("CONFIRMED", first.path("status").asText());
        assertEquals("CONFIRMED", replay.path("status").asText());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM contract WHERE contract_number_normalized = 'IMP-003'", Integer.class));
    }

    @Test
    void validationCannotOverwriteConcurrentConfirmation() throws Exception {
        Session session = editableSession();
        JsonNode job = upload(session, ImportTemplate.Module.CONTRACT, List.of(contract("IMP-RACE-001", "状态机并发", null)));
        String id = job.path("id").asText();
        assertEquals("VALIDATED", validate(session, id).path("status").asText());
        validationLockProbe.block(id);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<JsonNode>> validation = executor.submit(() -> rest.exchange(
                    url("/api/v1/import-jobs/" + id + "/validate"), HttpMethod.POST,
                    new HttpEntity<>(session.headers()), JsonNode.class));
            assertTrue(validationLockProbe.awaitTaskLock(), "Validation did not acquire its task lock");

            Future<ResponseEntity<JsonNode>> confirmation = executor.submit(() -> {
                HttpHeaders headers = session.headers();
                headers.set("Idempotency-Key", "confirm-import-race");
                return rest.exchange(url("/api/v1/import-jobs/" + id + "/confirm"), HttpMethod.POST,
                        new HttpEntity<>(headers), JsonNode.class);
            });
            awaitImportJobLockWait(id, confirmation);
            assertFalse(confirmation.isDone(), "Confirmation must wait for the validation task-row lock");
            validationLockProbe.releaseTaskLock();

            assertEquals(HttpStatus.OK, validation.get(10, TimeUnit.SECONDS).getStatusCode());
            ResponseEntity<JsonNode> confirmed = confirmation.get(10, TimeUnit.SECONDS);
            assertEquals(HttpStatus.OK, confirmed.getStatusCode());
            assertEquals("CONFIRMED", confirmed.getBody().path("status").asText());
        } finally {
            validationLockProbe.releaseTaskLock();
        }

        assertEquals("CONFIRMED", confirm(session, id, "confirm-import-race").path("status").asText());
        HttpHeaders changedKey = session.headers();
        changedKey.set("Idempotency-Key", "confirm-import-race-other");
        ResponseEntity<JsonNode> rejected = rest.exchange(url("/api/v1/import-jobs/" + id + "/confirm"), HttpMethod.POST,
                new HttpEntity<>(changedKey), JsonNode.class);
        assertEquals(HttpStatus.CONFLICT, rejected.getStatusCode());
        assertEquals("IDEMPOTENCY_KEY_REUSED", rejected.getBody().path("code").asText());
        assertEquals("CONFIRMED", jdbc.queryForObject("SELECT status_code FROM import_job WHERE id = ?", String.class, id));
    }

    private void awaitImportJobLockWait(String id, Future<?> confirmation) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            try {
                Integer matchingWaits = jdbc.queryForObject("""
                    SELECT COUNT(*)
                    FROM performance_schema.data_lock_waits waits
                    JOIN performance_schema.data_locks requesting
                      ON waits.REQUESTING_ENGINE_LOCK_ID = requesting.ENGINE_LOCK_ID
                    JOIN performance_schema.data_locks blocking
                      ON waits.BLOCKING_ENGINE_LOCK_ID = blocking.ENGINE_LOCK_ID
                    WHERE requesting.ENGINE_TRANSACTION_ID <> blocking.ENGINE_TRANSACTION_ID
                      AND requesting.OBJECT_SCHEMA = DATABASE()
                      AND requesting.OBJECT_NAME = 'import_job'
                      AND requesting.INDEX_NAME = 'PRIMARY'
                      AND REPLACE(requesting.LOCK_DATA, CHAR(39), '') = ?
                      AND blocking.OBJECT_SCHEMA = DATABASE()
                      AND blocking.OBJECT_NAME = 'import_job'
                      AND blocking.INDEX_NAME = 'PRIMARY'
                      AND REPLACE(blocking.LOCK_DATA, CHAR(39), '') = ?
                        """, Integer.class, id, id);
                if (matchingWaits != null && matchingWaits > 0) return;
            } catch (org.springframework.dao.DataAccessException unavailablePerformanceSchema) {
                long observationDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
                while (System.nanoTime() < observationDeadline) {
                    if (confirmation.isDone()) throw new AssertionError("Confirmation completed instead of waiting for the task-row lock");
                    Thread.sleep(25);
                }
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("The confirmation request did not reach a MySQL task-row lock wait");
    }

    private byte[] replaceFirstExportedValue(ImportTemplate template, byte[] workbook, String column, String value) {
        List<List<String>> rows = new XlsxCodec().read(new java.io.ByteArrayInputStream(workbook), template);
        List<String> changed = new ArrayList<>(rows.getFirst());
        changed.set(template.columns().indexOf(column), value);
        return XlsxTestWorkbook.templateWorkbook(template, List.of(changed));
    }

    private JsonNode upload(Session session, ImportTemplate.Module module, List<List<String>> rows) {
        ImportTemplate template = module == ImportTemplate.Module.BUDGET ? ImportTemplate.budgetV2() : ImportTemplate.contractV2();
        return uploadWorkbook(session, module, XlsxTestWorkbook.templateWorkbook(template, rows));
    }

    private JsonNode upload(Session session, ImportTemplate.Module module, ImportTemplate template, List<List<String>> rows) {
        return uploadWorkbook(session, module, XlsxTestWorkbook.templateWorkbook(template, rows));
    }

    private JsonNode uploadWorkbook(Session session, ImportTemplate.Module module, byte[] bytes) {
        return uploadWorkbook(session, module, 2026, bytes);
    }

    private JsonNode uploadWorkbook(Session session, ImportTemplate.Module module, int year, byte[] bytes) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        ByteArrayResource file = new ByteArrayResource(bytes) { @Override public String getFilename() { return "controlled.xlsx"; } };
        HttpHeaders fileHeaders = new HttpHeaders();
        fileHeaders.setContentDispositionFormData("file", file.getFilename());
        fileHeaders.setContentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        body.add("file", new HttpEntity<>(file, fileHeaders));
        HttpHeaders headers = session.headers();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/import-jobs?module=" + module.name() + "&year=" + year), HttpMethod.POST,
                new HttpEntity<>(body, headers), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode(), () -> "upload response: " + response.getBody());
        return response.getBody();
    }

    private JsonNode validate(Session session, String id) {
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/import-jobs/" + id + "/validate"), HttpMethod.POST,
                new HttpEntity<>(session.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private JsonNode confirm(Session session, String id, String key) {
        HttpHeaders headers = session.headers(); headers.set("Idempotency-Key", key);
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/import-jobs/" + id + "/confirm"), HttpMethod.POST,
                new HttpEntity<>(headers), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return response.getBody();
    }

    private List<String> budget(String name, String annualWan, String contractId) {
        return List.of(name, "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", "", "", annualWan, "0", "0", "0", "0",
                "", "", "", "", "", "true", contractId == null ? "" : contractId, contractId == null ? "" : "MONTH_01",
                contractId == null ? "" : "0", "", "", "", "", "", "", "", "");
    }

    private List<String> budgetV3(String name, String contractId, String paymentAmount, String writeOffAmount) {
        ImportTemplate template = ImportTemplate.budgetV3();
        List<String> row = new ArrayList<>(java.util.Collections.nCopies(template.columns().size(), ""));
        Map<String, String> values = Map.ofEntries(
                Map.entry("modelVersion", "DETAIL"), Map.entry("projectName", name),
                Map.entry("primaryCategoryCode", "CAT_1_OPERATIONS"),
                Map.entry("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS"),
                Map.entry("projectStartDate", "2026-01-01"), Map.entry("expectedAcceptanceDate", "2026-12-31"),
                Map.entry("previousYearExecuted", "1000.01"), Map.entry("projectAmount", "200000.02"),
                Map.entry("approvalAmount", "190000.03"), Map.entry("quarterOneTotal", "0"),
                Map.entry("quarterTwoTotal", "0"), Map.entry("quarterThreeTotal", "0"), Map.entry("quarterFourTotal", "0"),
                Map.entry("budgetAmountDescription", "年度预算说明"), Map.entry("remarks", "项目备注"),
                Map.entry("active", "true"), Map.entry("contractFiscalYear", "2025"), Map.entry("contractId", contractId),
                Map.entry("paymentStatusCode", "PAID"), Map.entry("paymentDate", "2025-05-06"),
                Map.entry("paymentAmount", paymentAmount), Map.entry("writeOffAmount", writeOffAmount),
                Map.entry("writeOffDate", "2025-05-07"), Map.entry("executionRemarks", "首期跨年支付"),
                Map.entry("businessGroupName", "数据组"), Map.entry("ownerName", "张三"));
        values.forEach((column, value) -> row.set(template.columns().indexOf(column), value));
        return List.copyOf(row);
    }

    private static Map<String, String> rowMap(ImportTemplate template, List<String> values) {
        Map<String, String> result = new java.util.LinkedHashMap<>();
        for (int index = 0; index < template.columns().size(); index++) {
            result.put(template.columns().get(index), index < values.size() ? values.get(index) : "");
        }
        return result;
    }

    private List<List<String>> sourceBudgetRows(int rootCount, java.util.function.IntUnaryOperator detailCount, String contractId) {
        UUID departmentId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        List<List<String>> rows = new ArrayList<>();
        for (int root = 0; root < rootCount; root++) {
            String name = "导入单元格限制预算 " + root;
            String projectId = insertBudgetProject(name, departmentId);
            for (int detail = 0; detail < detailCount.applyAsInt(root); detail++) {
                List<String> row = new ArrayList<>(budget(name, "100", contractId));
                row.set(3, "2026-01-01");
                row.set(4, "2026-12-31");
                row.set(17, "MONTH_%02d".formatted(detail + 1));
                row.set(21, "true");
                row.set(22, departmentId.toString());
                row.set(25, projectId);
                row.set(26, "0");
                rows.add(row);
            }
        }
        return rows;
    }

    private List<String> contract(String number, String name, String archiveStatus) {
        return List.of(number, name, "true", "", "", "", "", "", "", archiveStatus == null ? "" : archiveStatus, "", "", "", "", "", "", "", "",
                "", "", "", "", "", "", "", "", "", "", "");
    }

    private List<String> contractV3(
            ImportTemplate template, String number, String name, int sortOrder, String clauseText,
            String payableAmount, String paymentStatus, String paymentDate) {
        Map<String, String> values = new java.util.HashMap<>();
        values.put("contractNumber", number);
        values.put("name", name);
        values.put("active", "true");
        values.put("counterparty", "示例厂商");
        values.put("signedDate", "2026-01-02");
        values.put("totalAmount", "675000.29");
        values.put("vendorGroupName", "示例集团");
        values.put("projectOwnerName", "项目经理");
        values.put("executionLineSortOrder", Integer.toString(sortOrder));
        values.put("clauseText", clauseText);
        values.put("clausePayableAmount", payableAmount);
        values.put("clausePaymentStatus", paymentStatus);
        values.put("clausePaymentDate", paymentDate);
        values.put("taxIncludedAmount", payableAmount);
        values.put("taxExcludedAmount", payableAmount);
        values.put("executionLineActive", "true");
        return template.columns().stream().map(column -> values.getOrDefault(column, "")).toList();
    }

    private Session editableSession() {
        Session session = login();
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/auth/edit-grant"), HttpMethod.POST,
                new HttpEntity<>(Map.of("password", PASSWORD), session.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return session;
    }

    private Session login() {
        return login(USERNAME, PASSWORD);
    }

    private Session login(String username, String password) {
        Session csrf = csrf();
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/auth/login"), HttpMethod.POST,
                new HttpEntity<>(Map.of("username", username, "password", password), csrf.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return csrf.withSession(cookie(response.getHeaders(), "SESSION"));
    }

    private Session csrf() {
        ResponseEntity<JsonNode> response = rest.getForEntity(url("/api/v1/auth/csrf"), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return new Session(cookie(response.getHeaders(), "XSRF-TOKEN"), null, response.getBody().path("token").asText(), response.getBody().path("headerName").asText());
    }

    private void insertUser() {
        insertUser(EDITOR_ID, USERNAME, Set.of("BUDGET_VIEW", "BUDGET_EDIT", "CONTRACT_VIEW", "CONTRACT_EDIT"));
    }

    private void insertUser(UUID userId, String username, Set<String> permissions) {
        jdbc.update("INSERT INTO iam_user (id, username, display_name, password_hash, status, created_at, updated_at) VALUES (?, ?, ?, ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                userId.toString(), username, username, passwords.encode(PASSWORD));
        String role = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at) VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))", role, "ROLE_" + username.toUpperCase().replace('.', '_'), username);
        jdbc.update("INSERT INTO user_role (user_id, role_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))", userId.toString(), role);
        jdbc.update("INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at) VALUES (?, ?, 'ALL', NULL, UTC_TIMESTAMP(6))", UUID.randomUUID().toString(), userId.toString());
        for (String permission : permissions) {
            String id = UUID.randomUUID().toString();
            jdbc.update("INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at) VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))", id, permission, permission);
            jdbc.update("INSERT INTO role_permission (role_id, permission_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))", role, id);
        }
    }

    private String insertContract(int year, String number) {
        jdbc.update("INSERT IGNORE INTO fiscal_year (fiscal_year, status, version, created_at, created_by, updated_at, updated_by) VALUES (?, 'OPEN', 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')", year);
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO contract (id, fiscal_year, contract_number_raw, contract_number_normalized, name, active, version, created_at, created_by, updated_at, updated_by) VALUES (?, ?, ?, ?, ?, TRUE, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')",
                id, year, number, number, number);
        return id;
    }

    private String insertBudgetProject(String name, UUID departmentId) {
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO budget_project (id, fiscal_year, project_name, primary_category_code, secondary_category_code, project_start_date,
                    expected_acceptance_date, annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                    quarter_three_total_cents, quarter_four_total_cents, active, department_id, version, created_at, created_by,
                    updated_at, updated_by)
                VALUES (?, 2026, ?, 'CAT_1_OPERATIONS', 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS', '2026-01-01', '2026-12-31', 1000000, 0, 0, 0, 0, TRUE, ?, 0,
                    UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, id, name, departmentId.toString());
        return id;
    }

    private void insertBudgetMonthlyDetail(String projectId, String contractId, String monthCode) {
        jdbc.update("""
                INSERT INTO budget_monthly_detail (id, fiscal_year, budget_project_id, month_code, contract_id,
                    planned_amount_cents, active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, ?, ?, ?, TRUE, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, UUID.randomUUID().toString(), projectId, monthCode, contractId,
                "MONTH_01".equals(monthCode) ? 123_456L : 789_012L);
    }

    private void deleteIfPresent(String table) {
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = ?", Integer.class, table);
        if (exists != null && exists > 0) jdbc.update("DELETE FROM " + table);
    }

    private String url(String path) { return "http://localhost:" + port + path; }
    private static String cookie(HttpHeaders headers, String name) { return headers.get(HttpHeaders.SET_COOKIE).stream().filter(v -> v.startsWith(name + "=")).findFirst().orElseThrow().split(";", 2)[0]; }

    record Session(String csrfCookie, String sessionCookie, String csrfToken, String csrfHeader) {
        HttpHeaders headers() {
            HttpHeaders headers = new HttpHeaders(); headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("Cookie", csrfCookie + (sessionCookie == null ? "" : "; " + sessionCookie)); headers.set(csrfHeader, csrfToken); return headers;
        }
        Session withSession(String session) { return new Session(csrfCookie, session, csrfToken, csrfHeader); }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestProbeConfiguration {
        @Bean
        @Primary
        BlockingImportValidationLockProbe importValidationLockProbe() {
            return new BlockingImportValidationLockProbe();
        }
    }

    static final class BlockingImportValidationLockProbe implements ImportValidationLockProbe {
        private volatile String targetId;
        private volatile CountDownLatch taskLocked = new CountDownLatch(1);
        private volatile CountDownLatch releaseTaskLock = new CountDownLatch(1);
        private final AtomicInteger acquisitions = new AtomicInteger();

        void reset() {
            targetId = null;
            taskLocked = new CountDownLatch(1);
            releaseTaskLock = new CountDownLatch(1);
            acquisitions.set(0);
        }

        void block(String id) { targetId = id; }
        boolean awaitTaskLock() throws InterruptedException { return taskLocked.await(10, TimeUnit.SECONDS); }
        void releaseTaskLock() { releaseTaskLock.countDown(); }

        @Override
        public void afterTaskLock(UUID id) {
            if (id.toString().equals(targetId) && acquisitions.incrementAndGet() == 1) {
                taskLocked.countDown();
                try {
                    if (!releaseTaskLock.await(10, TimeUnit.SECONDS)) {
                        throw new AssertionError("The test did not release the validation task lock");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while holding the validation task lock", exception);
                }
            }
        }
    }
}
