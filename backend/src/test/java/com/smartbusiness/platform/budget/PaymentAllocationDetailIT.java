package com.smartbusiness.platform.budget;

import java.sql.DriverManager;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PaymentAllocationDetailIT {

    private static final String EXTERNAL_JDBC_URL = System.getenv("PAYMENT_ALLOCATION_DETAIL_TEST_JDBC_URL");
    private static final String EXTERNAL_USERNAME = System.getenv("PAYMENT_ALLOCATION_DETAIL_TEST_USERNAME");
    private static final String EXTERNAL_PASSWORD = System.getenv("PAYMENT_ALLOCATION_DETAIL_TEST_PASSWORD");
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withUsername("platform_test")
            .withPassword("platform_test_password");

    private static final UUID EDITOR_ID = UUID.fromString("77777777-7777-7777-7777-777777777771");
    private static final UUID SECOND_EDITOR_ID = UUID.fromString("77777777-7777-7777-7777-777777777772");
    private static final UUID DEPARTMENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID HIDDEN_DEPARTMENT_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String USERNAME = "payment.detail.editor";
    private static final String SECOND_USERNAME = "payment.detail.editor.two";
    private static final String PASSWORD = "integration-only-password";
    private static final String CONTRACT_ID = "10000000-0000-0000-0000-000000000061";
    private static final String OTHER_CONTRACT_ID = "10000000-0000-0000-0000-000000000062";
    private static final String LEGACY_CONTRACT_ID = "10000000-0000-0000-0000-000000000063";
    private static final String EXECUTION_LINE_ID = "20000000-0000-0000-0000-000000000061";
    private static final String LEGACY_EXECUTION_LINE_ID = "20000000-0000-0000-0000-000000000063";
    private static final String PROJECT_ID = "30000000-0000-0000-0000-000000000061";
    private static final String PROJECT_B_ID = "30000000-0000-0000-0000-000000000062";
    private static final String HIDDEN_PROJECT_ID = "30000000-0000-0000-0000-000000000063";
    private static final String LEGACY_SOURCE_PROJECT_ID = "30000000-0000-0000-0000-000000000064";
    private static final String PAID_DETAIL_ID = "40000000-0000-0000-0000-000000000061";
    private static final String ACCRUED_DETAIL_ID = "40000000-0000-0000-0000-000000000062";
    private static final String ALTERNATE_PAID_DETAIL_ID = "40000000-0000-0000-0000-000000000063";
    private static final String OTHER_CONTRACT_DETAIL_ID = "40000000-0000-0000-0000-000000000064";
    private static final String PAID_DETAIL_B_ID = "40000000-0000-0000-0000-000000000065";
    private static final String HIDDEN_PAID_DETAIL_ID = "40000000-0000-0000-0000-000000000066";
    private static final String LEGACY_MONTHLY_DETAIL_ID = "50000000-0000-0000-0000-000000000061";
    private static final String LEGACY_SOURCE_MONTHLY_DETAIL_ID = "50000000-0000-0000-0000-000000000062";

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
            if (result.getInt(1) != 0) throw new IllegalStateException("External payment-allocation schema must be empty");
        } catch (java.sql.SQLException exception) {
            throw new IllegalStateException("Cannot verify external payment-allocation schema", exception);
        }
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TestRestTemplate rest;

    @LocalServerPort
    private int port;

    @BeforeEach
    void setUp() {
        clearFixtureData();
        Set<String> permissions = Set.of("BUDGET_VIEW", "BUDGET_EDIT", "CONTRACT_VIEW", "CONTRACT_EDIT");
        insertUser(EDITOR_ID, USERNAME, "ROLE_PAYMENT_DETAIL_EDITOR", permissions);
        insertUser(SECOND_EDITOR_ID, SECOND_USERNAME, "ROLE_PAYMENT_DETAIL_EDITOR_TWO", permissions);
        insertFixture();
    }

    @Test
    void allocatesOnlyToPaidDetailTargetsAndLeavesTheAuthoritativePaymentUnchanged() {
        SessionCookies editor = editableEditor();

        ResponseEntity<JsonNode> created = allocate(editor, "detail-allocation-created", PAID_DETAIL_ID, "60000");

        assertEquals(HttpStatus.OK, created.getStatusCode());
        assertEquals("0", created.getBody().path("version").asText());
        assertEquals("CONTRACT_DETAIL", created.getBody().path("targetModel").asText());
        assertEquals(PAID_DETAIL_ID, created.getBody().path("budgetContractDetailId").asText());
        assertEquals(EXECUTION_LINE_ID, created.getBody().path("executionLineId").asText());
        assertEquals("60000", created.getBody().path("allocationAmountCents").asText());
        assertEquals("100000", created.getBody().path("sourcePaymentAmountCents").asText());
        assertEquals("60000", created.getBody().path("allocatedAmountCents").asText());
        assertEquals("40000", created.getBody().path("remainingUnallocatedCents").asText());
        Map<String, Object> allocation = jdbc.queryForMap("""
                SELECT target_model, budget_contract_detail_id, execution_line_id, allocation_amount_cents
                FROM contract_payment_allocation
                """);
        assertEquals("CONTRACT_DETAIL", allocation.get("target_model"));
        assertEquals(PAID_DETAIL_ID, allocation.get("budget_contract_detail_id"));
        assertEquals(EXECUTION_LINE_ID, allocation.get("execution_line_id"));
        assertEquals(60000L, ((Number) allocation.get("allocation_amount_cents")).longValue());
        Map<String, Object> payment = jdbc.queryForMap("""
                SELECT payment_status, actual_payment_date, payment_amount_cents, version
                FROM contract_execution_line WHERE id = ?
                """, EXECUTION_LINE_ID);
        assertEquals("PAID", payment.get("payment_status"));
        assertEquals(java.sql.Date.valueOf("2025-12-20"), payment.get("actual_payment_date"));
        assertEquals(100000L, ((Number) payment.get("payment_amount_cents")).longValue());
        assertEquals(4L, ((Number) payment.get("version")).longValue());

        ResponseEntity<JsonNode> accrued = allocate(editor, "detail-allocation-accrued", ACCRUED_DETAIL_ID, "1");
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, accrued.getStatusCode());
        assertEquals("PAYMENT_ALLOCATION_TARGET_NOT_PAID", accrued.getBody().path("code").asText());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM contract_payment_allocation", Integer.class));
    }

    @Test
    void rejectsAContractDetailTargetThatBelongsToAnotherContract() {
        SessionCookies editor = editableEditor();

        ResponseEntity<JsonNode> response = allocate(
                editor, "detail-allocation-contract-mismatch", OTHER_CONTRACT_DETAIL_ID, "1");

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, response.getStatusCode());
        assertEquals("PAYMENT_ALLOCATION_CONTRACT_MISMATCH", response.getBody().path("code").asText());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM contract_payment_allocation", Integer.class));
    }

    @Test
    void keepsLegacyRequestsCompatibleAndPreventsRebindingExistingDetailAllocations() {
        SessionCookies editor = editableEditor();

        ResponseEntity<JsonNode> legacy = allocateLegacy(
                editor, "legacy-allocation-created", LEGACY_MONTHLY_DETAIL_ID, "100");
        assertEquals(HttpStatus.OK, legacy.getStatusCode());
        assertEquals("0", legacy.getBody().path("version").asText());
        assertEquals("LEGACY_MONTHLY", legacy.getBody().path("targetModel").asText());
        assertEquals(LEGACY_MONTHLY_DETAIL_ID, legacy.getBody().path("monthlyDetailId").asText());

        ResponseEntity<JsonNode> created = allocate(
                editor, "detail-allocation-to-correct", PAID_DETAIL_ID, "60000");
        assertEquals(HttpStatus.OK, created.getStatusCode());
        String allocationId = created.getBody().path("id").asText();

        Map<String, Object> correctedBody = detailAllocationBody(PAID_DETAIL_ID, "55000");
        correctedBody.put("id", allocationId);
        correctedBody.put("version", "0");
        ResponseEntity<JsonNode> corrected = postAllocation(editor, "detail-allocation-corrected", correctedBody);
        assertEquals(HttpStatus.OK, corrected.getStatusCode());
        assertEquals("1", corrected.getBody().path("version").asText());
        assertEquals("55000", corrected.getBody().path("allocationAmountCents").asText());

        Map<String, Object> reboundBody = detailAllocationBody(ALTERNATE_PAID_DETAIL_ID, "55000");
        reboundBody.put("id", allocationId);
        reboundBody.put("version", "1");
        ResponseEntity<JsonNode> rebound = postAllocation(editor, "detail-allocation-rebound", reboundBody);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, rebound.getStatusCode());
        assertEquals("PAYMENT_ALLOCATION_IMMUTABLE_LINK", rebound.getBody().path("code").asText());
        assertEquals(PAID_DETAIL_ID, jdbc.queryForObject(
                "SELECT budget_contract_detail_id FROM contract_payment_allocation WHERE id = ?",
                String.class, allocationId));
        assertEquals(1L, jdbc.queryForObject(
                "SELECT version FROM contract_payment_allocation WHERE id = ?", Long.class, allocationId));
    }

    @Test
    void readsSourceAllocationsAndSearchesCrossYearTargetsWithAnExactRemainingBalance() {
        SessionCookies editor = editableEditor();
        assertEquals(HttpStatus.OK,
                allocate(editor, "source-view-project-a", PAID_DETAIL_ID, "60000").getStatusCode());
        assertEquals(HttpStatus.OK,
                allocate(editor, "source-view-project-b", PAID_DETAIL_B_ID, "25000").getStatusCode());

        ResponseEntity<JsonNode> source = rest.exchange(url(
                        "/api/v1/contract-years/2025/execution-lines/" + EXECUTION_LINE_ID + "/payment-allocations"),
                HttpMethod.GET, new HttpEntity<>(editor.headers()), JsonNode.class);

        assertEquals(HttpStatus.OK, source.getStatusCode());
        assertEquals(EXECUTION_LINE_ID, source.getBody().path("executionLineId").asText());
        assertEquals(CONTRACT_ID, source.getBody().path("contractId").asText());
        assertEquals("100000", source.getBody().path("sourcePaymentAmountCents").asText());
        assertEquals("85000", source.getBody().path("allocatedAmountCents").asText());
        assertEquals("15000", source.getBody().path("remainingUnallocatedCents").asText());
        assertEquals(false, source.getBody().path("hasHiddenAllocations").asBoolean());
        assertEquals(2, source.getBody().path("allocations").size());
        assertEquals(Set.of("Goal06 预算项目甲", "Goal06 预算项目乙"),
                Set.of(source.getBody().path("allocations").get(0).path("targetProjectName").asText(),
                        source.getBody().path("allocations").get(1).path("targetProjectName").asText()));

        ResponseEntity<JsonNode> targets = rest.exchange(url(
                        "/api/v1/contract-years/2025/execution-lines/" + EXECUTION_LINE_ID
                                + "/allocation-targets?query=Goal06&limit=20"),
                HttpMethod.GET, new HttpEntity<>(editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, targets.getStatusCode());
        assertEquals(3, targets.getBody().path("items").size());
        assertEquals(false, targets.getBody().path("page").path("hasNext").asBoolean());
        assertEquals("2026", targets.getBody().path("items").get(0).path("budgetFiscalYear").asText());
    }

    @Test
    void includesLegacyAndHiddenAllocationsInTheBalanceWithoutLeakingHiddenTargetLabels() {
        SessionCookies editor = editableEditor();
        assertEquals(HttpStatus.OK,
                allocate(editor, "source-view-visible-allocation", PAID_DETAIL_ID, "60000").getStatusCode());
        insertExistingAllocation("60000000-0000-0000-0000-000000000061", "LEGACY_MONTHLY",
                LEGACY_SOURCE_MONTHLY_DETAIL_ID, null, "15000");
        insertExistingAllocation("60000000-0000-0000-0000-000000000062", "CONTRACT_DETAIL",
                null, HIDDEN_PAID_DETAIL_ID, "10000");

        ResponseEntity<JsonNode> source = sourceView(editor);

        assertEquals(HttpStatus.OK, source.getStatusCode());
        assertEquals("85000", source.getBody().path("allocatedAmountCents").asText());
        assertEquals("15000", source.getBody().path("remainingUnallocatedCents").asText());
        assertEquals(true, source.getBody().path("hasHiddenAllocations").asBoolean());
        assertEquals(2, source.getBody().path("allocations").size());
        String responseText = source.getBody().toString();
        assertEquals(false, responseText.contains("Goal06 权限外项目"));
        assertEquals(true, responseText.contains("LEGACY_MONTHLY"));

        ResponseEntity<JsonNode> targets = targetOptions(editor, "", null, 20);
        assertEquals(HttpStatus.OK, targets.getStatusCode());
        assertEquals(false, targets.getBody().toString().contains("Goal06 权限外项目"));
    }

    @Test
    void pagesTargetOptionsWithoutDuplicatesAndRejectsACursorFromAnotherQuery() {
        SessionCookies editor = editableEditor();

        ResponseEntity<JsonNode> first = targetOptions(editor, "Goal06", null, 1);
        assertEquals(HttpStatus.OK, first.getStatusCode());
        assertEquals(1, first.getBody().path("items").size());
        assertEquals(true, first.getBody().path("page").path("hasNext").asBoolean());
        String cursor = first.getBody().path("page").path("nextCursor").asText();
        String firstId = first.getBody().path("items").get(0).path("budgetContractDetailId").asText();

        ResponseEntity<JsonNode> second = targetOptions(editor, "Goal06", cursor, 1);
        assertEquals(HttpStatus.OK, second.getStatusCode());
        assertEquals(1, second.getBody().path("items").size());
        assertEquals(false, firstId.equals(
                second.getBody().path("items").get(0).path("budgetContractDetailId").asText()));

        ResponseEntity<JsonNode> mismatched = targetOptions(editor, "another-query", cursor, 1);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, mismatched.getStatusCode());
        assertEquals("PAYMENT_ALLOCATION_TARGET_CURSOR_INVALID", mismatched.getBody().path("code").asText());
    }

    @Test
    void readsTheSameAllocationFromItsTargetAndListsPaidSourcesForThatTarget() {
        SessionCookies editor = editableEditor();
        JsonNode projectA = allocate(editor, "target-view-project-a", PAID_DETAIL_ID, "60000").getBody();
        assertNotNull(projectA);
        assertEquals(HttpStatus.OK,
                allocate(editor, "target-view-project-b", PAID_DETAIL_B_ID, "25000").getStatusCode());

        ResponseEntity<JsonNode> target = rest.exchange(url(
                        "/api/v1/budget-years/2026/contract-details/" + PAID_DETAIL_ID
                                + "/payment-allocations"),
                HttpMethod.GET, new HttpEntity<>(editor.headers()), JsonNode.class);

        assertEquals(HttpStatus.OK, target.getStatusCode());
        assertEquals(PAID_DETAIL_ID, target.getBody().path("budgetContractDetailId").asText());
        assertEquals("60000", target.getBody().path("receivedAllocatedAmountCents").asText());
        assertEquals(1, target.getBody().path("allocations").size());
        JsonNode fromTarget = target.getBody().path("allocations").get(0);
        assertEquals(projectA.path("id").asText(), fromTarget.path("id").asText());
        assertEquals(projectA.path("version").asText(), fromTarget.path("version").asText());
        assertEquals(projectA.path("allocationAmountCents").asText(),
                fromTarget.path("allocationAmountCents").asText());
        assertEquals("100000", fromTarget.path("sourcePaymentAmountCents").asText());
        assertEquals("85000", fromTarget.path("sourceAllocatedAmountCents").asText());
        assertEquals("15000", fromTarget.path("sourceRemainingUnallocatedCents").asText());

        ResponseEntity<JsonNode> sources = rest.exchange(url(
                        "/api/v1/budget-years/2026/contract-details/" + PAID_DETAIL_ID
                                + "/allocation-sources?limit=20"),
                HttpMethod.GET, new HttpEntity<>(editor.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, sources.getStatusCode());
        assertEquals(1, sources.getBody().path("items").size());
        assertEquals(EXECUTION_LINE_ID,
                sources.getBody().path("items").get(0).path("executionLineId").asText());
        assertEquals("100000",
                sources.getBody().path("items").get(0).path("sourcePaymentAmountCents").asText());
        assertEquals(false, sources.getBody().path("page").path("hasNext").asBoolean());
    }

    @Test
    void retiresReactivatesAndRejectsAStaleAllocationVersion() {
        SessionCookies editor = editableEditor();
        JsonNode created = allocate(editor, "allocation-lifecycle-created", PAID_DETAIL_ID, "60000").getBody();
        assertNotNull(created);
        String allocationId = created.path("id").asText();

        Map<String, Object> retiredBody = detailAllocationBody(PAID_DETAIL_ID, "60000");
        retiredBody.put("id", allocationId);
        retiredBody.put("version", "0");
        retiredBody.put("active", false);
        ResponseEntity<JsonNode> retired = postAllocation(editor, "allocation-lifecycle-retired", retiredBody);
        assertEquals(HttpStatus.OK, retired.getStatusCode());
        assertEquals("1", retired.getBody().path("version").asText());
        assertEquals(false, retired.getBody().path("active").asBoolean());
        assertEquals("100000", retired.getBody().path("remainingUnallocatedCents").asText());

        Map<String, Object> reactivatedBody = detailAllocationBody(PAID_DETAIL_ID, "55000");
        reactivatedBody.put("id", allocationId);
        reactivatedBody.put("version", "1");
        reactivatedBody.put("active", true);
        ResponseEntity<JsonNode> reactivated = postAllocation(
                editor, "allocation-lifecycle-reactivated", reactivatedBody);
        assertEquals(HttpStatus.OK, reactivated.getStatusCode());
        assertEquals("2", reactivated.getBody().path("version").asText());
        assertEquals("45000", reactivated.getBody().path("remainingUnallocatedCents").asText());

        Map<String, Object> staleBody = detailAllocationBody(PAID_DETAIL_ID, "50000");
        staleBody.put("id", allocationId);
        staleBody.put("version", "1");
        staleBody.put("active", true);
        ResponseEntity<JsonNode> stale = postAllocation(editor, "allocation-lifecycle-stale", staleBody);
        assertEquals(HttpStatus.CONFLICT, stale.getStatusCode());
        assertEquals("OPTIMISTIC_LOCK_CONFLICT", stale.getBody().path("code").asText());

        ResponseEntity<JsonNode> target = rest.exchange(url(
                        "/api/v1/budget-years/2026/contract-details/" + PAID_DETAIL_ID
                                + "/payment-allocations"),
                HttpMethod.GET, new HttpEntity<>(editor.headers()), JsonNode.class);
        JsonNode persisted = target.getBody().path("allocations").get(0);
        assertEquals("2", persisted.path("version").asText());
        assertEquals("55000", persisted.path("allocationAmountCents").asText());
        assertEquals(true, persisted.path("active").asBoolean());
    }

    @Test
    void serializesConcurrentDetailAllocationsAndConcurrentCorrections() throws Exception {
        SessionCookies firstEditor = editableEditor(USERNAME);
        SessionCookies secondEditor = editableEditor(SECOND_USERNAME);

        List<ResponseEntity<JsonNode>> creates = runTogether(
                () -> allocate(firstEditor, "concurrent-detail-a", PAID_DETAIL_ID, "60000"),
                () -> allocate(secondEditor, "concurrent-detail-b", PAID_DETAIL_B_ID, "60000"));
        assertEquals(1, creates.stream().filter(response -> response.getStatusCode() == HttpStatus.OK).count());
        assertEquals(1, creates.stream().filter(
                response -> response.getStatusCode() == HttpStatus.UNPROCESSABLE_ENTITY).count());
        assertEquals("60000", sourceView(firstEditor).getBody().path("allocatedAmountCents").asText());

        clearAllocationsAndIdempotency();
        JsonNode created = allocate(firstEditor, "correction-created", PAID_DETAIL_ID, "60000").getBody();
        assertNotNull(created);
        Map<String, Object> firstCorrection = detailAllocationBody(PAID_DETAIL_ID, "50000");
        firstCorrection.put("id", created.path("id").asText());
        firstCorrection.put("version", "0");
        Map<String, Object> secondCorrection = detailAllocationBody(PAID_DETAIL_ID, "40000");
        secondCorrection.put("id", created.path("id").asText());
        secondCorrection.put("version", "0");

        List<ResponseEntity<JsonNode>> corrections = runTogether(
                () -> postAllocation(firstEditor, "concurrent-correction-a", firstCorrection),
                () -> postAllocation(secondEditor, "concurrent-correction-b", secondCorrection));
        assertEquals(1, corrections.stream().filter(response -> response.getStatusCode() == HttpStatus.OK).count());
        assertEquals(1, corrections.stream().filter(response -> response.getStatusCode() == HttpStatus.CONFLICT).count());
        assertEquals("1", sourceView(firstEditor).getBody().path("allocations").get(0).path("version").asText());
    }

    @Test
    void replaysTheSameAllocationRequestAndRejectsAChangedBodyForTheSameKey() {
        SessionCookies editor = editableEditor();

        ResponseEntity<JsonNode> created = allocate(editor, "allocation-network-retry", PAID_DETAIL_ID, "60000");
        ResponseEntity<JsonNode> replay = allocate(editor, "allocation-network-retry", PAID_DETAIL_ID, "60000");
        ResponseEntity<JsonNode> changed = allocate(editor, "allocation-network-retry", PAID_DETAIL_ID, "50000");

        assertEquals(HttpStatus.OK, created.getStatusCode());
        assertEquals(HttpStatus.OK, replay.getStatusCode());
        assertEquals(created.getBody().path("id").asText(), replay.getBody().path("id").asText());
        assertEquals(created.getBody().path("version").asText(), replay.getBody().path("version").asText());
        assertEquals(HttpStatus.CONFLICT, changed.getStatusCode());
        assertEquals("IDEMPOTENCY_KEY_REUSED", changed.getBody().path("code").asText());
        assertEquals(1, sourceView(editor).getBody().path("allocations").size());
    }

    @Test
    void preservesAllocationCapacityWhenPaymentReductionRacesWithANewAllocation() throws Exception {
        SessionCookies contractEditor = editableEditor(USERNAME);
        SessionCookies allocationEditor = editableEditor(SECOND_USERNAME);

        List<ResponseEntity<JsonNode>> responses = runTogether(
                () -> lowerAuthoritativePayment(contractEditor, "concurrent-payment-lower", "60000"),
                () -> allocate(allocationEditor, "concurrent-payment-allocation", PAID_DETAIL_ID, "80000"));

        assertEquals(1, responses.stream().filter(response -> response.getStatusCode() == HttpStatus.OK).count());
        assertEquals(1, responses.stream().filter(
                response -> response.getStatusCode() == HttpStatus.UNPROCESSABLE_ENTITY).count());
        JsonNode source = sourceView(contractEditor).getBody();
        long payment = Long.parseLong(source.path("sourcePaymentAmountCents").asText());
        long allocated = Long.parseLong(source.path("allocatedAmountCents").asText());
        assertEquals(true, allocated <= payment);
        assertEquals(Long.toString(payment - allocated), source.path("remainingUnallocatedCents").asText());
    }

    @Test
    void activeAllocationBlocksBudgetDetailRebindingRetirementAndNonAllocatableStatus() {
        SessionCookies editor = editableEditor();
        assertEquals(HttpStatus.OK,
                allocate(editor, "budget-detail-protection-allocation", PAID_DETAIL_ID, "60000").getStatusCode());

        ResponseEntity<JsonNode> rebound = saveBudgetDetail(
                editor, "budget-detail-protection-rebind", OTHER_CONTRACT_ID, "PAID", true);
        ResponseEntity<JsonNode> retired = saveBudgetDetail(
                editor, "budget-detail-protection-retire", CONTRACT_ID, "PAID", false);
        ResponseEntity<JsonNode> accrued = saveBudgetDetail(
                editor, "budget-detail-protection-accrued", CONTRACT_ID, "ACCRUED", true);

        for (ResponseEntity<JsonNode> response : List.of(rebound, retired, accrued)) {
            assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, response.getStatusCode());
            assertEquals("BUDGET_DETAIL_HAS_ACTIVE_ALLOCATIONS", response.getBody().path("code").asText());
        }
        Map<String, Object> stored = jdbc.queryForMap("""
                SELECT contract_id, payment_status_code, active, version
                FROM budget_contract_detail WHERE id = ?
                """, PAID_DETAIL_ID);
        assertEquals(CONTRACT_ID, stored.get("contract_id"));
        assertEquals("PAID", stored.get("payment_status_code"));
        assertEquals(true, stored.get("active"));
        assertEquals(1L, ((Number) stored.get("version")).longValue());
    }

    @Test
    void budgetDetailRebindingAndAllocationCreationSerializeToOneConsistentOutcome() throws Exception {
        SessionCookies budgetEditor = editableEditor(USERNAME);
        SessionCookies allocationEditor = editableEditor(SECOND_USERNAME);

        List<ResponseEntity<JsonNode>> responses = runTogether(
                () -> saveBudgetDetail(budgetEditor, "concurrent-budget-detail-rebind", OTHER_CONTRACT_ID, "PAID", true),
                () -> allocate(allocationEditor, "concurrent-budget-detail-allocation", PAID_DETAIL_ID, "60000"));

        assertEquals(1, responses.stream().filter(response -> response.getStatusCode() == HttpStatus.OK).count());
        assertEquals(1, responses.stream().filter(
                response -> response.getStatusCode() == HttpStatus.UNPROCESSABLE_ENTITY).count());
        ResponseEntity<JsonNode> rejected = responses.stream()
                .filter(response -> response.getStatusCode() == HttpStatus.UNPROCESSABLE_ENTITY)
                .findFirst().orElseThrow();
        assertEquals(true, Set.of("BUDGET_DETAIL_HAS_ACTIVE_ALLOCATIONS", "PAYMENT_ALLOCATION_CONTRACT_MISMATCH")
                .contains(rejected.getBody().path("code").asText()));

        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM contract_payment_allocation allocation
                JOIN budget_contract_detail detail ON detail.id = allocation.budget_contract_detail_id
                JOIN contract_execution_line source_line ON source_line.id = allocation.execution_line_id
                WHERE allocation.active = TRUE
                  AND (detail.active = FALSE OR detail.payment_status_code <> 'PAID'
                       OR detail.contract_id <> source_line.contract_id)
                """, Integer.class));
    }

    private ResponseEntity<JsonNode> allocate(
            SessionCookies session, String idempotencyKey, String detailId, String cents) {
        return postAllocation(session, idempotencyKey, detailAllocationBody(detailId, cents));
    }

    private ResponseEntity<JsonNode> saveBudgetDetail(
            SessionCookies session,
            String idempotencyKey,
            String contractId,
            String paymentStatus,
            boolean active) {
        Map<String, Object> detail = new java.util.LinkedHashMap<>();
        detail.put("id", PAID_DETAIL_ID);
        detail.put("version", "1");
        detail.put("contractFiscalYear", 2025);
        detail.put("contractId", contractId);
        detail.put("paymentStatusCode", paymentStatus);
        detail.put("paymentDate", "PAID".equals(paymentStatus) ? "2026-01-20" : null);
        detail.put("paymentAmountCents", "100000");
        detail.put("active", active);
        Map<String, Object> project = new java.util.LinkedHashMap<>();
        project.put("id", PROJECT_ID);
        project.put("version", "3");
        project.put("modelVersion", "DETAIL");
        project.put("projectName", "Goal06 预算项目甲");
        project.put("primaryCategoryCode", "CAT_1_OPERATIONS");
        project.put("secondaryCategoryCode", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS");
        project.put("departmentId", DEPARTMENT_ID.toString());
        project.put("active", true);
        project.put("contractDetails", List.of(detail));
        return rest.exchange(url("/api/v1/budget-years/2026/projects/detail-batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(project)), withIdempotency(session, idempotencyKey)),
                JsonNode.class);
    }

    private Map<String, Object> detailAllocationBody(String detailId, String cents) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("targetModel", "CONTRACT_DETAIL");
        body.put("budgetContractDetailId", detailId);
        body.put("executionLineId", EXECUTION_LINE_ID);
        body.put("allocationAmountCents", cents);
        return body;
    }

    private ResponseEntity<JsonNode> allocateLegacy(
            SessionCookies session, String idempotencyKey, String monthlyDetailId, String cents) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("monthlyDetailId", monthlyDetailId);
        body.put("executionLineId", LEGACY_EXECUTION_LINE_ID);
        body.put("allocationAmountCents", cents);
        return postAllocation(session, idempotencyKey, body);
    }

    private ResponseEntity<JsonNode> postAllocation(
            SessionCookies session, String idempotencyKey, Map<String, Object> body) {
        return rest.exchange(url("/api/v1/budget-years/2026/payment-allocations"), HttpMethod.POST,
                new HttpEntity<>(body, withIdempotency(session, idempotencyKey)), JsonNode.class);
    }

    private ResponseEntity<JsonNode> sourceView(SessionCookies session) {
        return rest.exchange(url("/api/v1/contract-years/2025/execution-lines/" + EXECUTION_LINE_ID
                        + "/payment-allocations"), HttpMethod.GET,
                new HttpEntity<>(session.headers()), JsonNode.class);
    }

    private ResponseEntity<JsonNode> targetOptions(
            SessionCookies session, String query, String cursor, int limit) {
        StringBuilder path = new StringBuilder("/api/v1/contract-years/2025/execution-lines/")
                .append(EXECUTION_LINE_ID).append("/allocation-targets?limit=").append(limit);
        if (query != null && !query.isBlank()) path.append("&query=").append(query);
        if (cursor != null) path.append("&cursor=").append(cursor);
        return rest.exchange(url(path.toString()), HttpMethod.GET,
                new HttpEntity<>(session.headers()), JsonNode.class);
    }

    private ResponseEntity<JsonNode> lowerAuthoritativePayment(
            SessionCookies session,
            String idempotencyKey,
            String amountCents) {
        Map<String, Object> line = new java.util.LinkedHashMap<>();
        line.put("id", EXECUTION_LINE_ID);
        line.put("version", "4");
        line.put("sortOrder", 1);
        line.put("paymentStatus", "PAID");
        line.put("actualPaymentDate", "2025-12-20");
        line.put("paymentAmountCents", amountCents);
        line.put("active", true);
        Map<String, Object> contract = new java.util.LinkedHashMap<>();
        contract.put("id", CONTRACT_ID);
        contract.put("version", "2");
        contract.put("contractNumber", "HT-G06-001");
        contract.put("name", "Goal06 分摊合同");
        contract.put("active", true);
        contract.put("departmentId", DEPARTMENT_ID.toString());
        contract.put("executionLines", List.of(line));
        return rest.exchange(url("/api/v1/contract-years/2025/sheet/batch-save"), HttpMethod.POST,
                new HttpEntity<>(Map.of("items", List.of(contract)), withIdempotency(session, idempotencyKey)),
                JsonNode.class);
    }

    private List<ResponseEntity<JsonNode>> runTogether(
            Callable<ResponseEntity<JsonNode>> first,
            Callable<ResponseEntity<JsonNode>> second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<JsonNode>> firstResult = executor.submit(synchronizedCall(first, ready, start));
            Future<ResponseEntity<JsonNode>> secondResult = executor.submit(synchronizedCall(second, ready, start));
            assertEquals(true, ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            return List.of(firstResult.get(20, TimeUnit.SECONDS), secondResult.get(20, TimeUnit.SECONDS));
        }
    }

    private Callable<ResponseEntity<JsonNode>> synchronizedCall(
            Callable<ResponseEntity<JsonNode>> request,
            CountDownLatch ready,
            CountDownLatch start) {
        return () -> {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("concurrent start timed out");
            return request.call();
        };
    }

    private SessionCookies editableEditor() {
        return editableEditor(USERNAME);
    }

    private SessionCookies editableEditor(String username) {
        SessionCookies session = login(username);
        ResponseEntity<JsonNode> response = rest.exchange(url("/api/v1/auth/edit-grant"), HttpMethod.POST,
                new HttpEntity<>(Map.of("password", PASSWORD), session.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return session;
    }

    private SessionCookies login() {
        return login(USERNAME);
    }

    private SessionCookies login(String username) {
        ResponseEntity<JsonNode> csrf = rest.getForEntity(url("/api/v1/auth/csrf"), JsonNode.class);
        assertEquals(HttpStatus.OK, csrf.getStatusCode());
        SessionCookies anonymous = new SessionCookies(cookie(csrf.getHeaders(), "XSRF-TOKEN"), null,
                csrf.getBody().path("token").asText(), csrf.getBody().path("headerName").asText());
        ResponseEntity<JsonNode> login = rest.exchange(url("/api/v1/auth/login"), HttpMethod.POST,
                new HttpEntity<>(Map.of("username", username, "password", PASSWORD), anonymous.headers()), JsonNode.class);
        assertEquals(HttpStatus.OK, login.getStatusCode());
        return anonymous.withSession(cookie(login.getHeaders(), "SESSION"));
    }

    private HttpHeaders withIdempotency(SessionCookies session, String key) {
        HttpHeaders headers = session.headers();
        headers.set("Idempotency-Key", key);
        return headers;
    }

    private void insertFixture() {
        jdbc.update("""
                INSERT IGNORE INTO fiscal_year (
                    fiscal_year, status, version, created_at, created_by, updated_at, updated_by)
                VALUES (2025, 'OPEN', 0, UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """);
        jdbc.update("""
                INSERT INTO contract (
                    id, fiscal_year, contract_number_raw, contract_number_normalized, name, active,
                    department_id, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2025, 'HT-G06-001', 'HT-G06-001', 'Goal06 分摊合同', TRUE,
                    ?, 2, UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, CONTRACT_ID, DEPARTMENT_ID.toString());
        jdbc.update("""
                INSERT INTO contract (
                    id, fiscal_year, contract_number_raw, contract_number_normalized, name, active,
                    department_id, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2025, 'HT-G06-002', 'HT-G06-002', 'Goal06 其他合同', TRUE,
                    ?, 0, UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, OTHER_CONTRACT_ID, DEPARTMENT_ID.toString());
        jdbc.update("""
                INSERT INTO contract (
                    id, fiscal_year, contract_number_raw, contract_number_normalized, name, active,
                    department_id, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, 'HT-G06-LEGACY', 'HT-G06-LEGACY', 'Goal06 历史月度合同', TRUE,
                    ?, 0, UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, LEGACY_CONTRACT_ID, DEPARTMENT_ID.toString());
        jdbc.update("""
                INSERT INTO contract_execution_line (
                    id, contract_id, sort_order, payment_status, actual_payment_date,
                    payment_amount_cents, active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, 1, 'PAID', '2025-12-20', 100000, TRUE, 4,
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, EXECUTION_LINE_ID, CONTRACT_ID);
        jdbc.update("""
                INSERT INTO contract_execution_line (
                    id, contract_id, sort_order, payment_status, actual_payment_date,
                    payment_amount_cents, active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, 1, 'PAID', '2026-01-10', 100000, TRUE, 0,
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, LEGACY_EXECUTION_LINE_ID, LEGACY_CONTRACT_ID);
        jdbc.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, model_version, project_name, primary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                    quarter_three_total_cents, quarter_four_total_cents, active, department_id, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, 'DETAIL', 'Goal06 预算项目甲', 'CAT_1_OPERATIONS',
                    200000, 0, 0, 0, 0, TRUE, ?, 3,
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, PROJECT_ID, DEPARTMENT_ID.toString());
        jdbc.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, model_version, project_name, primary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                    quarter_three_total_cents, quarter_four_total_cents, active, department_id, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, 'DETAIL', 'Goal06 预算项目乙', 'CAT_1_OPERATIONS',
                    200000, 0, 0, 0, 0, TRUE, ?, 0,
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, PROJECT_B_ID, DEPARTMENT_ID.toString());
        insertProject(HIDDEN_PROJECT_ID, 2026, "Goal06 权限外项目", HIDDEN_DEPARTMENT_ID);
        insertProject(LEGACY_SOURCE_PROJECT_ID, 2025, "Goal06 历史来源项目", DEPARTMENT_ID);
        insertDetail(PAID_DETAIL_ID, "PAID");
        insertDetail(ACCRUED_DETAIL_ID, "ACCRUED");
        insertDetail(ALTERNATE_PAID_DETAIL_ID, "PAID");
        insertDetail(OTHER_CONTRACT_DETAIL_ID, "PAID", OTHER_CONTRACT_ID);
        insertDetail(PAID_DETAIL_B_ID, PROJECT_B_ID, "PAID", CONTRACT_ID);
        insertDetail(HIDDEN_PAID_DETAIL_ID, HIDDEN_PROJECT_ID, "PAID", CONTRACT_ID);
        jdbc.update("""
                INSERT INTO budget_monthly_detail (
                    id, fiscal_year, budget_project_id, month_code, contract_id,
                    planned_amount_cents, active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 'MONTH_01', ?, 100000, TRUE, 0,
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, LEGACY_MONTHLY_DETAIL_ID, PROJECT_ID, LEGACY_CONTRACT_ID);
        jdbc.update("""
                INSERT INTO budget_monthly_detail (
                    id, fiscal_year, budget_project_id, month_code, contract_id,
                    planned_amount_cents, active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2025, ?, 'MONTH_01', ?, 100000, TRUE, 0,
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, LEGACY_SOURCE_MONTHLY_DETAIL_ID, LEGACY_SOURCE_PROJECT_ID, CONTRACT_ID);
    }

    private void insertProject(String id, int year, String name, UUID departmentId) {
        jdbc.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, model_version, project_name, primary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                    quarter_three_total_cents, quarter_four_total_cents, active, department_id, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, 'DETAIL', ?, 'CAT_1_OPERATIONS',
                    100000, 0, 0, 0, 0, TRUE, ?, 0,
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, id, year, name, departmentId.toString());
    }

    private void insertDetail(String id, String paymentStatus) {
        insertDetail(id, paymentStatus, CONTRACT_ID);
    }

    private void insertDetail(String id, String paymentStatus, String contractId) {
        insertDetail(id, PROJECT_ID, paymentStatus, contractId);
    }

    private void insertDetail(String id, String projectId, String paymentStatus, String contractId) {
        jdbc.update("""
                INSERT INTO budget_contract_detail (
                    id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,
                    payment_status_code, payment_date, payment_amount_cents, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 2025, ?, ?, '2026-01-20', 100000, TRUE, 1,
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, id, projectId, contractId, paymentStatus);
    }

    private void clearFixtureData() {
        jdbc.update("DELETE FROM contract_payment_allocation");
        jdbc.update("DELETE FROM budget_monthly_detail");
        jdbc.update("DELETE FROM budget_contract_detail");
        jdbc.update("DELETE FROM budget_project");
        jdbc.update("DELETE FROM contract_execution_line");
        jdbc.update("DELETE FROM contract");
        jdbc.update("DELETE FROM role_permission");
        jdbc.update("DELETE FROM user_role");
        jdbc.update("DELETE FROM user_data_scope");
        jdbc.update("DELETE FROM iam_permission");
        jdbc.update("DELETE FROM iam_role");
        jdbc.update("DELETE FROM iam_user");
        jdbc.update("DELETE FROM audit_event");
        jdbc.update("DELETE FROM idempotency_record");
    }

    private void clearAllocationsAndIdempotency() {
        jdbc.update("DELETE FROM contract_payment_allocation");
        jdbc.update("DELETE FROM idempotency_record");
    }

    private void insertExistingAllocation(
            String id,
            String targetModel,
            String monthlyDetailId,
            String contractDetailId,
            String cents) {
        jdbc.update("""
                INSERT INTO contract_payment_allocation (
                    id, fiscal_year, target_model, budget_monthly_detail_id, budget_contract_detail_id,
                    legacy_monthly_detail_id, execution_line_id, allocation_amount_cents, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, TRUE, 0,
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, id,
                "LEGACY_MONTHLY".equals(targetModel) ? 2025 : 2026,
                targetModel, monthlyDetailId, contractDetailId, monthlyDetailId,
                EXECUTION_LINE_ID, Long.parseLong(cents));
    }

    private void insertUser(UUID userId, String username, String roleCode, Set<String> permissions) {
        jdbc.update("""
                INSERT INTO iam_user (id, username, display_name, password_hash, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, userId.toString(), username, username, passwordEncoder.encode(PASSWORD));
        String roleId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
                VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, roleId, roleCode, "Payment detail editor");
        jdbc.update("INSERT INTO user_role (user_id, role_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
                userId.toString(), roleId);
        jdbc.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), userId.toString(), DEPARTMENT_ID.toString());
        for (String permission : permissions) {
            String id = UUID.randomUUID().toString();
            jdbc.update("""
                    INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
                    VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                    ON DUPLICATE KEY UPDATE id = id
                    """, id, permission, permission);
            String persisted = jdbc.queryForObject(
                    "SELECT id FROM iam_permission WHERE permission_code = ?", String.class, permission);
            jdbc.update("INSERT INTO role_permission (role_id, permission_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
                    roleId, persisted);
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
