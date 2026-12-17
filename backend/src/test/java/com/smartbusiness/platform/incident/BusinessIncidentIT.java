package com.smartbusiness.platform.incident;

import java.sql.DriverManager;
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

import com.fasterxml.jackson.databind.JsonNode;
import com.smartbusiness.platform.contract.domain.ContractNumber;
import com.smartbusiness.platform.incident.application.IncidentAssociationLockProbe;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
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
import org.testcontainers.utility.MountableFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises incident permissions, lifecycle validation, associations and contract reference protection over HTTP. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(BusinessIncidentIT.TestProbeConfiguration.class)
@ActiveProfiles("test")
class BusinessIncidentIT {

    private static final String EXTERNAL_JDBC_URL = System.getenv("INCIDENT_TEST_JDBC_URL");
    private static final String EXTERNAL_USERNAME = System.getenv("INCIDENT_TEST_USERNAME");
    private static final String EXTERNAL_PASSWORD = System.getenv("INCIDENT_TEST_PASSWORD");

    private static final UUID EDITOR_ID = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID OTHER_EDITOR_ID = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID LEADER_ID = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID DEPARTMENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_DEPARTMENT_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String PASSWORD = "integration-only-password";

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
        if ((EXTERNAL_JDBC_URL == null || EXTERNAL_JDBC_URL.isBlank()) && MYSQL.isRunning()) MYSQL.stop();
    }

    private static void assertExternalSchemaIsEmpty() {
        try (var connection = DriverManager.getConnection(EXTERNAL_JDBC_URL, EXTERNAL_USERNAME, EXTERNAL_PASSWORD);
             var statement = connection.createStatement();
             var result = statement.executeQuery(
                     "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()")) {
            result.next();
            if (result.getInt(1) != 0) throw new IllegalStateException("External incident test schema must be empty");
        } catch (java.sql.SQLException exception) {
            throw new IllegalStateException("Cannot verify external incident test schema", exception);
        }
    }

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private TestRestTemplate rest;
    @Autowired private BlockingIncidentAssociationLockProbe associationLockProbe;
    @LocalServerPort private int port;

    @BeforeEach
    void setUp() {
        deleteIfPresent("incident_contract");
        deleteIfPresent("incident_budget_project");
        deleteIfPresent("business_incident");
        jdbcTemplate.update("DELETE FROM contract_payment_allocation");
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
        jdbcTemplate.update("UPDATE fiscal_year SET status = 'OPEN', version = 0 WHERE fiscal_year = 2026");
        jdbcTemplate.update("""
                INSERT INTO fiscal_year (
                    fiscal_year, status, version, created_at, created_by, updated_at, updated_by)
                VALUES (2027, 'OPEN', 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                ON DUPLICATE KEY UPDATE status = 'OPEN', version = 0,
                    updated_at = UTC_TIMESTAMP(6), updated_by = 'SYSTEM'
                """);
        jdbcTemplate.update("UPDATE dict_item SET active = TRUE, effective_from_year = 2026, effective_to_year = NULL "
                + "WHERE type_code IN ('INCIDENT_TYPE', 'INCIDENT_SEVERITY', 'INCIDENT_STATUS')");
        associationLockProbe.reset();
        insertUser(EDITOR_ID, "incident.editor",
                Set.of("INCIDENT_VIEW", "INCIDENT_EDIT", "CONTRACT_VIEW", "CONTRACT_EDIT"),
                "DEPARTMENT", DEPARTMENT_ID);
        insertUser(OTHER_EDITOR_ID, "incident.other-editor",
                Set.of("INCIDENT_VIEW", "INCIDENT_EDIT"), "DEPARTMENT", OTHER_DEPARTMENT_ID);
        insertUser(LEADER_ID, "incident.leader", Set.of("INCIDENT_VIEW"), "ALL", null);
    }

    @Test
    void pagesIncidentsWithARealScopeFilteredTotal() {
        SessionCookies editor = editable("incident.editor");
        SessionCookies otherEditor = editable("incident.other-editor");
        create(editor, "page-visible-one", incident("可见异常一", DEPARTMENT_ID, List.of(), List.of()));
        create(editor, "page-visible-two", incident("可见异常二", DEPARTMENT_ID, List.of(), List.of()));
        create(otherEditor, "page-hidden", incident("范围外异常", OTHER_DEPARTMENT_ID, List.of(), List.of()));

        ResponseEntity<JsonNode> first = rest.exchange(
                url("/api/v1/incidents?year=2026&page=1&pageSize=1"), HttpMethod.GET,
                new HttpEntity<>(editor.headers()), JsonNode.class);
        ResponseEntity<JsonNode> second = rest.exchange(
                url("/api/v1/incidents?year=2026&page=2&pageSize=1"), HttpMethod.GET,
                new HttpEntity<>(editor.headers()), JsonNode.class);

        assertEquals(HttpStatus.OK, first.getStatusCode());
        assertEquals(1, first.getBody().path("items").size());
        assertEquals(1, first.getBody().path("page").asInt());
        assertEquals(1, first.getBody().path("pageSize").asInt());
        assertEquals(2, first.getBody().path("total").asInt());
        assertTrue(first.getBody().path("hasNext").asBoolean());
        assertEquals(2, second.getBody().path("page").asInt());
        assertEquals(2, second.getBody().path("total").asInt());
        assertFalse(second.getBody().path("hasNext").asBoolean());
        assertFalse(first.getBody().path("items").get(0).path("id").asText()
                .equals(second.getBody().path("items").get(0).path("id").asText()));
        assertFalse(first.getBody().toString().contains("范围外异常"));
        assertFalse(second.getBody().toString().contains("范围外异常"));
    }

    @Test
    void listsOnlyTheApprovedBudgetWarningWithScopeAndDistinctEmptyStates() {
        SessionCookies editor = login("incident.editor");
        String visibleMismatch = insertBudgetProject("可见预警项目", DEPARTMENT_ID);
        String visibleMatch = insertBudgetProject("可见正常项目", DEPARTMENT_ID);
        String hiddenMismatch = insertBudgetProject("范围外预警项目", OTHER_DEPARTMENT_ID);
        setQuarterAmounts(visibleMismatch, 100_000L, 20_000L);
        setQuarterAmounts(visibleMatch, 100_000L, 25_000L);
        setQuarterAmounts(hiddenMismatch, 200_000L, 10_000L);

        ResponseEntity<JsonNode> warnings = rest.exchange(
                url("/api/v1/incident-warnings?year=2026&page=1&pageSize=20"), HttpMethod.GET,
                new HttpEntity<>(editor.headers()), JsonNode.class);

        assertEquals(HttpStatus.OK, warnings.getStatusCode());
        assertEquals("RESULTS", warnings.getBody().path("checkState").asText());
        assertEquals(1, warnings.getBody().path("total").asInt());
        JsonNode warning = warnings.getBody().path("items").get(0);
        assertEquals("QUARTER_TOTAL_MISMATCH", warning.path("code").asText());
        assertEquals(visibleMismatch, warning.path("budgetProjectId").asText());
        assertEquals("可见预警项目", warning.path("projectName").asText());
        assertEquals("100000", warning.path("annualExpectedExpenditureCents").asText());
        assertEquals("80000", warning.path("quarterPlanTotalCents").asText());
        assertEquals("-20000", warning.path("differenceCents").asText());
        assertFalse(warnings.getBody().toString().contains("范围外预警项目"));

        setQuarterAmounts(visibleMismatch, 100_000L, 25_000L);
        ResponseEntity<JsonNode> noWarnings = rest.exchange(
                url("/api/v1/incident-warnings?year=2026"), HttpMethod.GET,
                new HttpEntity<>(editor.headers()), JsonNode.class);
        assertEquals("NO_WARNINGS", noWarnings.getBody().path("checkState").asText());
        assertEquals(0, noWarnings.getBody().path("total").asInt());

        jdbcTemplate.update("UPDATE budget_project SET active = FALSE WHERE department_id = ?", DEPARTMENT_ID.toString());
        ResponseEntity<JsonNode> noRuleResults = rest.exchange(
                url("/api/v1/incident-warnings?year=2026"), HttpMethod.GET,
                new HttpEntity<>(editor.headers()), JsonNode.class);
        assertEquals("NO_RULE_RESULTS", noRuleResults.getBody().path("checkState").asText());
        assertEquals(0, noRuleResults.getBody().path("total").asInt());
    }

    @Test
    void managerCannotCreateOrAssociateOutsideTheirDataScopeAndLeaderIsReadOnly() {
        SessionCookies editor = editable("incident.editor");
        SessionCookies leader = login("incident.leader");
        String hiddenContract = insertContract("隐蔽合同", OTHER_DEPARTMENT_ID);
        String visibleContract = insertContract("可见合同", DEPARTMENT_ID);
        String secondVisibleContract = insertContract("第二可见合同", DEPARTMENT_ID);
        String visibleProject = insertBudgetProject("可见项目", DEPARTMENT_ID);
        String secondVisibleProject = insertBudgetProject("第二可见项目", DEPARTMENT_ID);

        ResponseEntity<JsonNode> deniedOwnScope = create(editor, "outside-own-scope", incident("越权异常", OTHER_DEPARTMENT_ID,
                List.of(visibleContract), List.of(visibleProject)));
        assertEquals(HttpStatus.FORBIDDEN, deniedOwnScope.getStatusCode());

        ResponseEntity<JsonNode> deniedAssociation = create(editor, "outside-association", incident("关联越权", DEPARTMENT_ID,
                List.of(hiddenContract), List.of(visibleProject)));
        assertEquals(HttpStatus.FORBIDDEN, deniedAssociation.getStatusCode());

        ResponseEntity<JsonNode> saved = create(editor, "scoped-incident", incident("授权异常", DEPARTMENT_ID,
                List.of(visibleContract, secondVisibleContract), List.of(visibleProject, secondVisibleProject)));
        assertEquals(HttpStatus.CREATED, saved.getStatusCode());
        assertEquals(2, saved.getBody().path("contracts").size());
        assertEquals(2, saved.getBody().path("budgetProjects").size());

        ResponseEntity<JsonNode> options = rest.exchange(url("/api/v1/incident-years/2026/contracts/options"), HttpMethod.GET,
                new HttpEntity<>(editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, options.getStatusCode());
        assertEquals(2, options.getBody().size());
        assertTrue(options.getBody().findValuesAsText("id").containsAll(List.of(visibleContract, secondVisibleContract)));

        ResponseEntity<JsonNode> leaderWrite = create(leader, "leader-write", incident("领导写入", DEPARTMENT_ID, List.of(), List.of()));
        assertEquals(HttpStatus.FORBIDDEN, leaderWrite.getStatusCode());
        ResponseEntity<JsonNode> leaderRead = rest.exchange(url("/api/v1/incidents?year=2026"), HttpMethod.GET,
                new HttpEntity<>(leader.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, leaderRead.getStatusCode());
        assertEquals(1, leaderRead.getBody().path("items").size());
    }

    @Test
    void managersWithMultipleDepartmentsOrOwnerScopeCanCreateWithAnExplicitLegalOwnership() {
        UUID multiUserId = UUID.fromString("44444444-4444-4444-4444-444444444441");
        UUID ownerUserId = UUID.fromString("44444444-4444-4444-4444-444444444442");
        UUID ownerScopeId = UUID.fromString("44444444-4444-4444-4444-444444444443");
        insertUser(multiUserId, "incident.multi-department", Set.of("INCIDENT_VIEW", "INCIDENT_EDIT"),
                "DEPARTMENT", DEPARTMENT_ID);
        jdbcTemplate.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), multiUserId.toString(), OTHER_DEPARTMENT_ID.toString());
        insertUser(ownerUserId, "incident.owner", Set.of("INCIDENT_VIEW", "INCIDENT_EDIT"),
                "OWNER", ownerScopeId);

        SessionCookies multiDepartment = editable("incident.multi-department");
        ResponseEntity<JsonNode> departmentSaved = create(multiDepartment, "multi-department-create",
                incident("多部门明确选 B", OTHER_DEPARTMENT_ID, List.of(), List.of()));
        assertEquals(HttpStatus.CREATED, departmentSaved.getStatusCode());
        assertEquals(OTHER_DEPARTMENT_ID.toString(), departmentSaved.getBody().path("departmentId").asText());

        UUID outsideDepartment = UUID.fromString("44444444-4444-4444-4444-444444444449");
        ResponseEntity<JsonNode> outside = create(multiDepartment, "multi-department-outside",
                incident("多部门越权", outsideDepartment, List.of(), List.of()));
        assertEquals(HttpStatus.FORBIDDEN, outside.getStatusCode());

        Map<String, Object> ownerBody = incident("负责人归属异常", DEPARTMENT_ID, List.of(), List.of());
        ownerBody.put("departmentId", null);
        ownerBody.put("ownerId", ownerScopeId.toString());
        SessionCookies owner = editable("incident.owner");
        ResponseEntity<JsonNode> ownerSaved = create(owner, "owner-scope-create", ownerBody);
        assertEquals(HttpStatus.CREATED, ownerSaved.getStatusCode());
        assertEquals(ownerScopeId.toString(), ownerSaved.getBody().path("ownerId").asText());
        assertTrue(ownerSaved.getBody().path("departmentId").isNull());
    }

    @Test
    void ordinaryUpdatePreservesContractAndBudgetAssociationsThatBecameInvisible() {
        SessionCookies editor = editable("incident.editor");
        String contractId = insertContract("后续不可见合同", DEPARTMENT_ID);
        String projectId = insertBudgetProject("后续不可见预算", DEPARTMENT_ID);
        JsonNode stored = create(editor, "hidden-association-create", incident(
                "隐藏关联差量保存", DEPARTMENT_ID, List.of(contractId), List.of(projectId))).getBody();
        jdbcTemplate.update("UPDATE contract SET department_id = ? WHERE id = ?",
                OTHER_DEPARTMENT_ID.toString(), contractId);
        jdbcTemplate.update("UPDATE budget_project SET department_id = ? WHERE id = ?",
                OTHER_DEPARTMENT_ID.toString(), projectId);

        ResponseEntity<JsonNode> masked = rest.exchange(
                url("/api/v1/incidents/" + stored.path("id").asText()), HttpMethod.GET,
                new HttpEntity<>(editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, masked.getStatusCode());
        assertEquals(0, masked.getBody().path("contracts").size());
        assertEquals(0, masked.getBody().path("budgetProjects").size());

        Map<String, Object> update = incident(
                "只修改普通字段", DEPARTMENT_ID, List.of(), List.of());
        update.put("version", stored.path("version").asText());
        ResponseEntity<JsonNode> updated = update(
                editor, stored.path("id").asText(), "hidden-association-update", update);

        assertEquals(HttpStatus.OK, updated.getStatusCode());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM incident_contract WHERE incident_id = ? AND active = TRUE",
                Integer.class, stored.path("id").asText()));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM incident_budget_project WHERE incident_id = ? AND active = TRUE",
                Integer.class, stored.path("id").asText()));
    }

    @Test
    void validatesActiveYearEffectiveDictionariesAndClosedResolutionDate() {
        SessionCookies editor = editable("incident.editor");
        Map<String, Object> closedWithoutDate = incident("未填关闭日期", DEPARTMENT_ID, List.of(), List.of());
        closedWithoutDate.put("statusCode", "CLOSED");
        ResponseEntity<JsonNode> closed = create(editor, "closed-date", closedWithoutDate);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, closed.getStatusCode());
        assertEquals("INCIDENT_RESOLVED_AT_REQUIRED", closed.getBody().path("code").asText());

        jdbcTemplate.update("UPDATE dict_item SET active = FALSE WHERE type_code = 'INCIDENT_SEVERITY' AND code = 'HIGH'");
        ResponseEntity<JsonNode> inactiveSeverity = create(editor, "inactive-severity", incident("停用严重度", DEPARTMENT_ID, List.of(), List.of()));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, inactiveSeverity.getStatusCode());
        assertEquals("DICTIONARY_ITEM_UNAVAILABLE", inactiveSeverity.getBody().path("code").asText());
        jdbcTemplate.update("UPDATE dict_item SET active = TRUE WHERE type_code = 'INCIDENT_SEVERITY' AND code = 'HIGH'");

        jdbcTemplate.update("UPDATE dict_item SET active = FALSE WHERE type_code = 'INCIDENT_STATUS' AND code = 'PENDING'");
        ResponseEntity<JsonNode> inactiveStatus = create(editor, "inactive-status", incident("停用状态", DEPARTMENT_ID, List.of(), List.of()));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, inactiveStatus.getStatusCode());
        assertEquals("DICTIONARY_ITEM_UNAVAILABLE", inactiveStatus.getBody().path("code").asText());
        jdbcTemplate.update("UPDATE dict_item SET active = TRUE WHERE type_code = 'INCIDENT_STATUS' AND code = 'PENDING'");

        jdbcTemplate.update("UPDATE dict_item SET active = FALSE WHERE type_code = 'INCIDENT_TYPE' AND code = 'OPERATIONAL'");
        ResponseEntity<JsonNode> inactive = create(editor, "inactive-dictionary", incident("停用字典", DEPARTMENT_ID, List.of(), List.of()));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, inactive.getStatusCode());
        assertEquals("DICTIONARY_ITEM_UNAVAILABLE", inactive.getBody().path("code").asText());

        jdbcTemplate.update("UPDATE dict_item SET active = TRUE, effective_from_year = 2027 WHERE type_code = 'INCIDENT_TYPE' AND code = 'OPERATIONAL'");
        ResponseEntity<JsonNode> crossYear = create(editor, "cross-year-dictionary", incident("跨年字典", DEPARTMENT_ID, List.of(), List.of()));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, crossYear.getStatusCode());
        assertEquals("DICTIONARY_ITEM_UNAVAILABLE", crossYear.getBody().path("code").asText());
    }

    @Test
    void updateRequiresCurrentVersionIsIdempotentAndClosedYearRejectsWrites() {
        SessionCookies editor = editable("incident.editor");
        JsonNode stored = create(editor, "create-update", incident("版本异常", DEPARTMENT_ID, List.of(), List.of())).getBody();
        Map<String, Object> update = incident("版本异常已更新", DEPARTMENT_ID, List.of(), List.of());
        update.put("version", stored.path("version").asText());
        ResponseEntity<JsonNode> first = update(editor, stored.path("id").asText(), "update-version", update);
        assertEquals(HttpStatus.OK, first.getStatusCode());
        ResponseEntity<JsonNode> stale = update(editor, stored.path("id").asText(), "update-stale", update);
        assertEquals(HttpStatus.CONFLICT, stale.getStatusCode());
        assertEquals("OPTIMISTIC_LOCK_CONFLICT", stale.getBody().path("code").asText());

        ResponseEntity<JsonNode> replay = update(editor, stored.path("id").asText(), "update-version", update);
        assertEquals(HttpStatus.OK, replay.getStatusCode());
        assertEquals(first.getBody().path("version").asText(), replay.getBody().path("version").asText());

        jdbcTemplate.update("UPDATE fiscal_year SET status = 'CLOSED' WHERE fiscal_year = 2026");
        ResponseEntity<JsonNode> closedYear = create(editor, "closed-year", incident("关闭年度", DEPARTMENT_ID, List.of(), List.of()));
        assertEquals(HttpStatus.CONFLICT, closedYear.getStatusCode());
        assertEquals("FISCAL_YEAR_NOT_WRITABLE", closedYear.getBody().path("code").asText());
    }

    @Test
    void createsOnlyWhenVersionIsOmitted() {
        SessionCookies editor = editable("incident.editor");
        ResponseEntity<JsonNode> omitted = create(editor, "create-omitted-version",
                incident("省略版本正常创建", DEPARTMENT_ID, List.of(), List.of()));
        assertEquals(HttpStatus.CREATED, omitted.getStatusCode());

        for (Object explicitVersion : new Object[] { null, "0", 0 }) {
            Map<String, Object> explicit = incident("显式版本必须被拒绝", DEPARTMENT_ID, List.of(), List.of());
            explicit.put("version", explicitVersion);
            ResponseEntity<JsonNode> response = create(editor, "create-explicit-version-" + String.valueOf(explicitVersion), explicit);
            assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, response.getStatusCode());
            assertEquals("VALIDATION_FAILED", response.getBody().path("code").asText());
        }
    }

    @Test
    void serializesAndRequiresCanonicalStringVersions() {
        SessionCookies editor = editable("incident.editor");
        JsonNode stored = create(editor, "version-text-create", incident("字符串版本", DEPARTMENT_ID, List.of(), List.of())).getBody();
        assertTrue(stored.path("version").isTextual());
        assertEquals("0", stored.path("version").asText());

        long largeVersion = 9_007_199_254_740_993L;
        String id = stored.path("id").asText();
        jdbcTemplate.update("UPDATE business_incident SET version = ? WHERE id = ?", largeVersion, id);
        ResponseEntity<JsonNode> detail = rest.exchange(url("/api/v1/incidents/" + id), HttpMethod.GET,
                new HttpEntity<>(editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, detail.getStatusCode());
        assertTrue(detail.getBody().path("version").isTextual());
        assertEquals("9007199254740993", detail.getBody().path("version").asText());

        Map<String, Object> update = incident("字符串版本已更新", DEPARTMENT_ID, List.of(), List.of());
        update.put("version", "9007199254740993");
        ResponseEntity<JsonNode> updated = update(editor, id, "version-text-update", update);
        assertEquals(HttpStatus.OK, updated.getStatusCode());
        assertTrue(updated.getBody().path("version").isTextual());
        assertEquals("9007199254740994", updated.getBody().path("version").asText());

        JsonNode strictStored = create(editor, "version-strict-create", incident("严格版本", DEPARTMENT_ID, List.of(), List.of())).getBody();
        Map<String, Object> numericVersion = incident("拒绝数字版本", DEPARTMENT_ID, List.of(), List.of());
        numericVersion.put("version", 0);
        ResponseEntity<JsonNode> numericResponse = update(editor, strictStored.path("id").asText(), "numeric-version", numericVersion);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, numericResponse.getStatusCode());
        assertEquals("VALIDATION_FAILED", numericResponse.getBody().path("code").asText());

        Map<String, Object> nonCanonicalVersion = incident("拒绝前导零版本", DEPARTMENT_ID, List.of(), List.of());
        nonCanonicalVersion.put("version", "01");
        ResponseEntity<JsonNode> nonCanonicalResponse = update(editor, strictStored.path("id").asText(), "noncanonical-version", nonCanonicalVersion);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, nonCanonicalResponse.getStatusCode());
        assertEquals("VALIDATION_FAILED", nonCanonicalResponse.getBody().path("code").asText());

        Map<String, Object> nonAsciiVersion = incident("拒绝非 ASCII 版本", DEPARTMENT_ID, List.of(), List.of());
        nonAsciiVersion.put("version", "١");
        ResponseEntity<JsonNode> nonAsciiResponse = update(editor, strictStored.path("id").asText(), "nonascii-version", nonAsciiVersion);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, nonAsciiResponse.getStatusCode());
        assertEquals("VALIDATION_FAILED", nonAsciiResponse.getBody().path("code").asText());

        Map<String, Object> overflowVersion = incident("拒绝越界版本", DEPARTMENT_ID, List.of(), List.of());
        overflowVersion.put("version", "9223372036854775808");
        ResponseEntity<JsonNode> overflowResponse = update(editor, strictStored.path("id").asText(), "overflow-version", overflowVersion);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, overflowResponse.getStatusCode());
        assertEquals("INCIDENT_VERSION_INVALID", overflowResponse.getBody().path("code").asText());

        Map<String, Object> nullVersion = incident("拒绝空版本", DEPARTMENT_ID, List.of(), List.of());
        nullVersion.put("version", null);
        ResponseEntity<JsonNode> nullResponse = update(editor, strictStored.path("id").asText(), "null-version", nullVersion);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, nullResponse.getStatusCode());
        assertEquals("VALIDATION_FAILED", nullResponse.getBody().path("code").asText());

        ResponseEntity<JsonNode> missingResponse = update(editor, strictStored.path("id").asText(), "missing-version",
                incident("拒绝缺失版本", DEPARTMENT_ID, List.of(), List.of()));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, missingResponse.getStatusCode());
        assertEquals("VALIDATION_FAILED", missingResponse.getBody().path("code").asText());
    }

    @Test
    void retainsRetiredAssociationHistoryAndBlocksContractDeactivation() {
        SessionCookies editor = editable("incident.editor");
        String contractId = insertContract("历史关联合同", DEPARTMENT_ID);
        String projectId = insertBudgetProject("历史关联项目", DEPARTMENT_ID);
        JsonNode stored = create(editor, "association-history-create", incident("关联历史", DEPARTMENT_ID,
                List.of(contractId), List.of(projectId))).getBody();

        Map<String, Object> removeAssociations = incident("关联历史已调整", DEPARTMENT_ID, List.of(), List.of());
        removeAssociations.put("version", stored.path("version").asText());
        ResponseEntity<JsonNode> updated = update(editor, stored.path("id").asText(), "association-history-remove", removeAssociations);
        assertEquals(HttpStatus.OK, updated.getStatusCode());
        assertEquals(0, updated.getBody().path("contracts").size());
        assertEquals(0, updated.getBody().path("budgetProjects").size());
        assertEquals(1, jdbcTemplate.queryForObject("""
                SELECT JSON_LENGTH(JSON_EXTRACT(before_json, '$.contracts'))
                FROM audit_event WHERE entity_type = 'business_incident' AND entity_id = ? AND action = 'UPDATED'
                ORDER BY occurred_at DESC LIMIT 1
                """, Integer.class, stored.path("id").asText()));
        assertEquals(0, jdbcTemplate.queryForObject("""
                SELECT JSON_LENGTH(JSON_EXTRACT(after_json, '$.contracts'))
                FROM audit_event WHERE entity_type = 'business_incident' AND entity_id = ? AND action = 'UPDATED'
                ORDER BY occurred_at DESC LIMIT 1
                """, Integer.class, stored.path("id").asText()));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM incident_contract WHERE incident_id = ?", Integer.class,
                stored.path("id").asText()));
        assertFalse(jdbcTemplate.queryForObject("SELECT active FROM incident_contract WHERE incident_id = ? AND contract_id = ?",
                Boolean.class, stored.path("id").asText(), contractId));
        assertNotNull(jdbcTemplate.queryForObject("SELECT retired_at FROM incident_contract WHERE incident_id = ? AND contract_id = ?",
                Object.class, stored.path("id").asText(), contractId));
        assertEquals(EDITOR_ID.toString(), jdbcTemplate.queryForObject(
                "SELECT retired_by FROM incident_contract WHERE incident_id = ? AND contract_id = ?", String.class,
                stored.path("id").asText(), contractId));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM incident_budget_project WHERE incident_id = ?", Integer.class,
                stored.path("id").asText()));
        assertFalse(jdbcTemplate.queryForObject("SELECT active FROM incident_budget_project WHERE incident_id = ? AND budget_project_id = ?",
                Boolean.class, stored.path("id").asText(), projectId));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT retired_at FROM incident_budget_project WHERE incident_id = ? AND budget_project_id = ?",
                Object.class, stored.path("id").asText(), projectId));
        assertEquals(EDITOR_ID.toString(), jdbcTemplate.queryForObject(
                "SELECT retired_by FROM incident_budget_project WHERE incident_id = ? AND budget_project_id = ?", String.class,
                stored.path("id").asText(), projectId));

        ResponseEntity<JsonNode> deactivation = rest.exchange(url("/api/v1/contract-years/2026/sheet/batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(Map.of("id", contractId, "version", "0", "contractNumber", "CONTRACT-" + contractId,
                        "name", "历史关联合同", "active", false, "departmentId", DEPARTMENT_ID.toString(),
                        "executionLines", List.of()))), withIdempotency(editor, "deactivate-history")),
                JsonNode.class);
        assertEquals(HttpStatus.CONFLICT, deactivation.getStatusCode(), () -> deactivation.getBody().toString());
        assertEquals("CONTRACT_REFERENCED", deactivation.getBody().path("code").asText());
        assertEquals(1, deactivation.getBody().path("impactSummary").path("incidents").asInt());
    }

    @Test
    void blocksContractDeactivationWithAccurateIncidentReferenceCount() {
        SessionCookies editor = editable("incident.editor");
        String contractId = insertContract("被异常引用合同", DEPARTMENT_ID);
        assertEquals(HttpStatus.CREATED, create(editor, "incident-one", incident("异常甲", DEPARTMENT_ID, List.of(contractId), List.of())).getStatusCode());
        assertEquals(HttpStatus.CREATED, create(editor, "incident-two", incident("异常乙", DEPARTMENT_ID, List.of(contractId), List.of())).getStatusCode());

        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/contract-years/2026/sheet/batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(Map.of("id", contractId, "version", "0", "contractNumber", "CONTRACT-" + contractId,
                        "name", "被异常引用合同", "active", false, "departmentId", DEPARTMENT_ID.toString(),
                        "executionLines", List.of()))), withIdempotency(editor, "deactivate-referenced")), JsonNode.class);
        assertEquals(HttpStatus.CONFLICT, response.getStatusCode(), () -> response.getBody().toString());
        assertEquals("CONTRACT_REFERENCED", response.getBody().path("code").asText());
        assertEquals(2, response.getBody().path("impactSummary").path("incidents").asInt());
        assertTrue(jdbcTemplate.queryForObject("SELECT active FROM contract WHERE id = ?", Boolean.class, contractId));
    }

    @Test
    void concurrentCreatesWithOppositeAssociationArraysWaitOnTheCanonicalFirstContractLock() throws Exception {
        SessionCookies editor = editable("incident.editor");
        List<String> contracts = orderedIds(insertContract("并发合同甲", DEPARTMENT_ID), insertContract("并发合同乙", DEPARTMENT_ID));
        List<String> projects = orderedIds(insertBudgetProject("并发项目甲", DEPARTMENT_ID), insertBudgetProject("并发项目乙", DEPARTMENT_ID));
        associationLockProbe.blockAfterFirstContractLock(UUID.fromString(contracts.getFirst()));

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<JsonNode>> first = executor.submit(() -> concurrentCreate(editor, "concurrent-contract-first",
                    incident("并发合同异常甲", DEPARTMENT_ID, contracts, projects)));
            try {
                assertTrue(associationLockProbe.awaitFirstLock());
                Future<ResponseEntity<JsonNode>> second = executor.submit(() -> concurrentCreate(editor, "concurrent-contract-second",
                        incident("并发合同异常乙", DEPARTMENT_ID, List.of(contracts.get(1), contracts.get(0)),
                                List.of(projects.get(1), projects.get(0)))));
                awaitAssociationLockWait("contract", contracts.getFirst());
                assertFalse(second.isDone(), "第二个 HTTP 事务必须等待第一个 canonical 合同关联锁");
                associationLockProbe.releaseFirstLock();

                assertEquals(HttpStatus.CREATED, first.get(10, TimeUnit.SECONDS).getStatusCode());
                assertEquals(HttpStatus.CREATED, second.get(10, TimeUnit.SECONDS).getStatusCode());
            } finally {
                associationLockProbe.releaseFirstLock();
            }
        }
    }

    @Test
    void concurrentCreatesWithOppositeBudgetArraysWaitOnTheCanonicalFirstBudgetProjectLock() throws Exception {
        SessionCookies editor = editable("incident.editor");
        List<String> projects = orderedIds(insertBudgetProject("并发预算项目甲", DEPARTMENT_ID), insertBudgetProject("并发预算项目乙", DEPARTMENT_ID));
        associationLockProbe.blockAfterFirstBudgetProjectLock(UUID.fromString(projects.getFirst()));

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<JsonNode>> first = executor.submit(() -> concurrentCreate(editor, "concurrent-budget-first",
                    incident("并发预算异常甲", DEPARTMENT_ID, List.of(), projects)));
            try {
                assertTrue(associationLockProbe.awaitFirstLock());
                Future<ResponseEntity<JsonNode>> second = executor.submit(() -> concurrentCreate(editor, "concurrent-budget-second",
                        incident("并发预算异常乙", DEPARTMENT_ID, List.of(), List.of(projects.get(1), projects.get(0)))));
                awaitAssociationLockWait("budget_project", projects.getFirst());
                assertFalse(second.isDone(), "第二个 HTTP 事务必须等待第一个 canonical 预算项目关联锁");
                associationLockProbe.releaseFirstLock();

                assertEquals(HttpStatus.CREATED, first.get(10, TimeUnit.SECONDS).getStatusCode());
                assertEquals(HttpStatus.CREATED, second.get(10, TimeUnit.SECONDS).getStatusCode());
            } finally {
                associationLockProbe.releaseFirstLock();
            }
        }
    }

    private Map<String, Object> incident(String title, UUID departmentId, List<String> contractIds, List<String> budgetProjectIds) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("year", 2026);
        body.put("title", title);
        body.put("occurredOn", "2026-06-10");
        body.put("typeCode", "OPERATIONAL");
        body.put("severityCode", "HIGH");
        body.put("statusCode", "PENDING");
        body.put("description", "异常描述");
        body.put("impactDescription", "影响说明");
        body.put("estimatedImpactCents", "9007199254740993");
        body.put("responsiblePerson", "负责人");
        body.put("responsibleDepartment", "责任部门");
        body.put("measuresTaken", "已采取措施");
        body.put("followUp", "后续跟进");
        body.put("resolution", null);
        body.put("resolvedAt", null);
        body.put("active", true);
        body.put("departmentId", departmentId.toString());
        body.put("businessGroupId", null);
        body.put("ownerId", null);
        body.put("contractIds", contractIds);
        body.put("budgetProjectIds", budgetProjectIds);
        return body;
    }

    private ResponseEntity<JsonNode> create(SessionCookies session, String key, Map<String, Object> body) {
        return rest.exchange(url("/api/v1/incidents"), HttpMethod.POST, new HttpEntity<>(body, withIdempotency(session, key)), JsonNode.class);
    }

    private ResponseEntity<JsonNode> update(SessionCookies session, String id, String key, Map<String, Object> body) {
        return rest.exchange(url("/api/v1/incidents/" + id), HttpMethod.PUT, new HttpEntity<>(body, withIdempotency(session, key)), JsonNode.class);
    }

    private ResponseEntity<JsonNode> concurrentCreate(SessionCookies session, String key, Map<String, Object> body) {
        return new TestRestTemplate().exchange(url("/api/v1/incidents"), HttpMethod.POST,
                new HttpEntity<>(body, withIdempotency(session, key)), JsonNode.class);
    }

    private void awaitAssociationLockWait(String table, String id) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Integer waits = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*)
                    FROM performance_schema.data_lock_waits waits
                    JOIN performance_schema.data_locks requesting
                      ON waits.REQUESTING_ENGINE_LOCK_ID = requesting.ENGINE_LOCK_ID
                    JOIN performance_schema.data_locks blocking
                      ON waits.BLOCKING_ENGINE_LOCK_ID = blocking.ENGINE_LOCK_ID
                    WHERE requesting.ENGINE_TRANSACTION_ID <> blocking.ENGINE_TRANSACTION_ID
                      AND requesting.OBJECT_SCHEMA = DATABASE()
                      AND requesting.OBJECT_NAME = ?
                      AND requesting.INDEX_NAME = 'PRIMARY'
                      AND requesting.LOCK_DATA = QUOTE(?)
                      AND blocking.OBJECT_SCHEMA = DATABASE()
                      AND blocking.OBJECT_NAME = ?
                      AND blocking.INDEX_NAME = 'PRIMARY'
                      AND blocking.LOCK_DATA = QUOTE(?)
                    """, Integer.class, table, id, table, id);
            if (waits != null && waits > 0) return;
            Thread.sleep(25);
        }
        List<Map<String, Object>> observedWaits = jdbcTemplate.queryForList("""
                SELECT requesting.OBJECT_NAME AS requesting_table,
                       requesting.INDEX_NAME AS requesting_index,
                       requesting.LOCK_DATA AS requesting_data,
                       requesting.LOCK_MODE AS requesting_mode,
                       blocking.OBJECT_NAME AS blocking_table,
                       blocking.INDEX_NAME AS blocking_index,
                       blocking.LOCK_DATA AS blocking_data,
                       blocking.LOCK_MODE AS blocking_mode
                FROM performance_schema.data_lock_waits waits
                JOIN performance_schema.data_locks requesting
                  ON waits.REQUESTING_ENGINE_LOCK_ID = requesting.ENGINE_LOCK_ID
                JOIN performance_schema.data_locks blocking
                  ON waits.BLOCKING_ENGINE_LOCK_ID = blocking.ENGINE_LOCK_ID
                """);
        throw new AssertionError("第二个 HTTP 请求没有到达 " + table
                + " 关联资源的 MySQL 行锁等待；当前等待=" + observedWaits);
    }

    private static List<String> orderedIds(String first, String second) {
        return List.of(first, second).stream().sorted().toList();
    }

    private SessionCookies editable(String username) {
        SessionCookies session = login(username);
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

    private String insertContract(String name, UUID departmentId) {
        String id = UUID.randomUUID().toString();
        String number = "CONTRACT-" + id;
        jdbcTemplate.update("""
                INSERT INTO contract (id, fiscal_year, contract_number_raw, contract_number_normalized, name, active,
                                      department_id, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, ?, ?, TRUE, ?, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, id, number, ContractNumber.normalize(number), name, departmentId.toString());
        return id;
    }

    private String insertBudgetProject(String name, UUID departmentId) {
        String id = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO budget_project (id, fiscal_year, project_name, primary_category_code, annual_expected_expenditure_cents,
                                            quarter_one_total_cents, quarter_two_total_cents, quarter_three_total_cents, quarter_four_total_cents,
                                            active, department_id, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 'CAT_1_OPERATIONS', 0, 0, 0, 0, 0, TRUE, ?, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, id, name, departmentId.toString());
        return id;
    }

    private void setQuarterAmounts(String projectId, long annualExpectedCents, long eachQuarterCents) {
        jdbcTemplate.update("""
                UPDATE budget_project
                SET annual_expected_expenditure_cents = ?, quarter_one_total_cents = ?,
                    quarter_two_total_cents = ?, quarter_three_total_cents = ?, quarter_four_total_cents = ?
                WHERE id = ?
                """, annualExpectedCents, eachQuarterCents, eachQuarterCents, eachQuarterCents, eachQuarterCents, projectId);
    }

    private void insertUser(UUID userId, String username, Set<String> permissions, String scope, UUID scopeTarget) {
        jdbcTemplate.update("""
                INSERT INTO iam_user (id, username, display_name, password_hash, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, userId.toString(), username, username, passwordEncoder.encode(PASSWORD));
        String roleId = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
                VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, roleId, "ROLE_" + username.toUpperCase().replace('.', '_'), username);
        jdbcTemplate.update("INSERT INTO user_role (user_id, role_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))", userId.toString(), roleId);
        jdbcTemplate.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, ?, ?, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), userId.toString(), scope, scopeTarget == null ? null : scopeTarget.toString());
        for (String permission : permissions) {
            String permissionId = UUID.randomUUID().toString();
            jdbcTemplate.update("""
                    INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
                    VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                    ON DUPLICATE KEY UPDATE id = id
                    """, permissionId, permission, permission);
            String persistedPermissionId = jdbcTemplate.queryForObject(
                    "SELECT id FROM iam_permission WHERE permission_code = ?", String.class, permission);
            jdbcTemplate.update("INSERT INTO role_permission (role_id, permission_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))", roleId, persistedPermissionId);
        }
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

    @TestConfiguration(proxyBeanMethods = false)
    static class TestProbeConfiguration {

        @Bean
        @Primary
        BlockingIncidentAssociationLockProbe incidentAssociationLockProbe() {
            return new BlockingIncidentAssociationLockProbe();
        }
    }

    static final class BlockingIncidentAssociationLockProbe implements IncidentAssociationLockProbe {
        private volatile UUID targetId;
        private volatile ResourceType targetType;
        private volatile CountDownLatch firstLocked = new CountDownLatch(1);
        private volatile CountDownLatch releaseFirstLock = new CountDownLatch(1);
        private final AtomicInteger acquiredLocks = new AtomicInteger();

        void blockAfterFirstContractLock(UUID contractId) {
            targetType = ResourceType.CONTRACT;
            targetId = contractId;
        }

        void blockAfterFirstBudgetProjectLock(UUID budgetProjectId) {
            targetType = ResourceType.BUDGET_PROJECT;
            targetId = budgetProjectId;
        }

        void reset() {
            targetId = null;
            targetType = null;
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
        public void afterContractLockAcquired(UUID contractId) {
            blockIfTarget(ResourceType.CONTRACT, contractId);
        }

        @Override
        public void afterBudgetProjectLockAcquired(UUID budgetProjectId) {
            blockIfTarget(ResourceType.BUDGET_PROJECT, budgetProjectId);
        }

        private void blockIfTarget(ResourceType type, UUID id) {
            if (type != targetType || !id.equals(targetId) || acquiredLocks.incrementAndGet() != 1) return;
            firstLocked.countDown();
            try {
                if (!releaseFirstLock.await(20, TimeUnit.SECONDS)) {
                    throw new AssertionError("测试未释放持有关联资源锁的事务");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待测试释放关联资源锁时被中断", exception);
            }
        }

        private enum ResourceType {
            CONTRACT,
            BUDGET_PROJECT
        }
    }
}
