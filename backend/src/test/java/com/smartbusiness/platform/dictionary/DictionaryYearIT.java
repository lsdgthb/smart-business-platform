package com.smartbusiness.platform.dictionary;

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
import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.year.FiscalYearClosingCheck;
import com.smartbusiness.platform.year.FiscalYearClosingIssue;
import com.smartbusiness.platform.year.FiscalYearService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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
 * Exercises migrated fiscal-year and dictionary rules through the actual MySQL, Flyway, and
 * cookie-session/CSRF security chain. The closing checker is a test-only Spring bean, proving
 * that future modules can block a close without modifying the year service.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(DictionaryYearIT.ClosingCheckConfiguration.class)
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class DictionaryYearIT {

    private static final UUID ADMIN_ID = UUID.fromString("66666666-6666-6666-6666-666666666666");
    private static final UUID USER_ID = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final String ADMIN_USERNAME = "year.manager";
    private static final String USER_USERNAME = "dictionary.reader";
    private static final String PASSWORD = "integration-only-password";
    private static final AtomicInteger IDEMPOTENCY_SEQUENCE = new AtomicInteger();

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
    private DictionaryResolver dictionaryResolver;

    @Autowired
    private FiscalYearService fiscalYearService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TestRestTemplate rest;

    @LocalServerPort
    private int port;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM role_permission");
        jdbcTemplate.update("DELETE FROM user_role");
        jdbcTemplate.update("DELETE FROM user_data_scope");
        jdbcTemplate.update("DELETE FROM iam_permission");
        jdbcTemplate.update("DELETE FROM iam_role");
        jdbcTemplate.update("DELETE FROM iam_user");
        jdbcTemplate.update("DELETE FROM audit_event");
        jdbcTemplate.update("DELETE FROM idempotency_record");
        jdbcTemplate.update("DELETE FROM dict_item WHERE type_code = 'BUDGET_STOCK_STATUS' AND code = 'CLOSE_RACE_PROBE'");
        jdbcTemplate.update("DELETE FROM dict_item WHERE type_code = 'BUDGET_STOCK_STATUS' AND code = 'IDEMP_DICT'");
        jdbcTemplate.update("DELETE FROM fiscal_year WHERE fiscal_year NOT IN (2025, 2026)");
        jdbcTemplate.update("UPDATE fiscal_year SET status = 'OPEN', version = 0 WHERE fiscal_year = 2026");
        jdbcTemplate.update("UPDATE dict_item SET active = TRUE WHERE type_code = 'BUDGET_STOCK_STATUS' AND code = 'STOCK_EXISTING'");
        insertUser(ADMIN_ID, ADMIN_USERNAME, Set.of("YEAR_MANAGE", "DICTIONARY_MANAGE"));
        insertUser(USER_ID, USER_USERNAME, Set.of("BUDGET_READ"));
    }

    @Test
    void writableCheckFailsFastOutsideAnActiveTransaction() {
        assertThrows(IllegalTransactionStateException.class, () -> fiscalYearService.assertWritable(2026));
    }

    @Test
    void rejectsAChildWhenItsRequestedParentDoesNotMatch() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> dictionaryResolver.requireActiveChild(
                        "CAT_2_1_DEDICATED_LINE", "BUDGET_CATEGORY", "CAT_1_OPERATIONS", 2026));

        assertEquals("DICTIONARY_ITEM_UNAVAILABLE", exception.code());
        assertEquals(List.of(
                "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS",
                "CAT_1_2_INFORMATION_SECURITY_OPERATIONS",
                "CAT_1_3_INFRASTRUCTURE_OPERATIONS"),
                dictionaryResolver.activeCandidates("BUDGET_CATEGORY", 2026, "CAT_1_OPERATIONS")
                        .stream().map(DictionaryItem::code).toList());
    }

    @Test
    void resolvesAnInactiveHistoricalValueButExcludesItFromNewCandidates() {
        jdbcTemplate.update("UPDATE dict_item SET active = FALSE WHERE type_code = 'BUDGET_STOCK_STATUS' AND code = 'STOCK_EXISTING'");

        DictionaryItem historical = dictionaryResolver.resolveHistorical("STOCK_EXISTING", "BUDGET_STOCK_STATUS");
        BusinessException exception = assertThrows(BusinessException.class,
                () -> dictionaryResolver.requireActive("STOCK_EXISTING", "BUDGET_STOCK_STATUS", 2026));

        assertEquals("存量", historical.labelRaw());
        assertFalse(historical.active());
        assertEquals("DICTIONARY_ITEM_UNAVAILABLE", exception.code());
        assertEquals(List.of("STOCK_NEW"), dictionaryResolver.activeCandidates("BUDGET_STOCK_STATUS", 2026, null)
                .stream().map(DictionaryItem::code).toList());
    }

    @Test
    void closedFiscalYearRejectsWritesAndRealTimeWritableCheck() {
        jdbcTemplate.update("UPDATE fiscal_year SET status = 'CLOSED' WHERE fiscal_year = 2026");

        BusinessException exception = assertThrows(BusinessException.class,
                () -> new TransactionTemplate(transactionManager).executeWithoutResult(
                        status -> fiscalYearService.assertWritable(2026)));
        assertEquals("FISCAL_YEAR_NOT_WRITABLE", exception.code());

        SessionCookies admin = login(ADMIN_USERNAME);
        grantEditAuthorization(admin);
        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "code", "STOCK_CLOSED_YEAR", "labelRaw", "closed-year", "effectiveFromYear", 2026,
                        "sortOrder", 99), admin.headers()),
                JsonNode.class);

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals("FISCAL_YEAR_NOT_WRITABLE", response.getBody().path("code").asText());
    }

    @Test
    void closedFiscalYearRejectsDictionaryLabelUpdatesAndDeactivation() {
        jdbcTemplate.update("UPDATE fiscal_year SET status = 'CLOSED' WHERE fiscal_year = 2026");
        SessionCookies admin = login(ADMIN_USERNAME);
        grantEditAuthorization(admin);

        ResponseEntity<JsonNode> labelUpdate = rest.exchange(
                url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items/STOCK_EXISTING/label"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("labelRaw", "关闭年度不可改名", "version", "0"), admin.headers()), JsonNode.class);
        ResponseEntity<JsonNode> deactivation = rest.exchange(
                url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items/STOCK_EXISTING/deactivate"), HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "0"), admin.headers()), JsonNode.class);

        assertEquals(HttpStatus.CONFLICT, labelUpdate.getStatusCode());
        assertEquals("FISCAL_YEAR_NOT_WRITABLE", labelUpdate.getBody().path("code").asText());
        assertEquals(HttpStatus.CONFLICT, deactivation.getStatusCode());
        assertEquals("FISCAL_YEAR_NOT_WRITABLE", deactivation.getBody().path("code").asText());
    }

    @Test
    void dictionaryWriteLocksEveryExistingFiscalYearInItsEffectiveRange() {
        jdbcTemplate.update("""
                INSERT INTO fiscal_year (fiscal_year, status, version, created_at, created_by, updated_at, updated_by)
                VALUES (2027, 'CLOSED', 0, UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """);
        SessionCookies admin = login(ADMIN_USERNAME);
        grantEditAuthorization(admin);

        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "code", "STOCK_RANGE_CLOSED", "labelRaw", "range-closed", "effectiveFromYear", 2026,
                        "sortOrder", 99), admin.headers()),
                JsonNode.class);

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals("FISCAL_YEAR_NOT_WRITABLE", response.getBody().path("code").asText());
    }

    @Test
    void registeredCheckerReturnsStructuredIssuesAndBlocksClose() {
        SessionCookies admin = login(ADMIN_USERNAME);
        grantEditAuthorization(admin);
        createFiscalYear(admin, 2027);

        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/admin/fiscal-years/2027/close"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "0"), admin.headers()),
                JsonNode.class);

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals("FISCAL_YEAR_CLOSE_BLOCKED", response.getBody().path("code").asText());
        assertEquals("QUARTER_TOTAL_MISMATCH", response.getBody().path("closingIssues").get(0).path("code").asText());
        assertEquals("budget-project-42", response.getBody().path("closingIssues").get(0).path("reference").asText());
        assertEquals("OPEN", jdbcTemplate.queryForObject(
                "SELECT status FROM fiscal_year WHERE fiscal_year = 2027", String.class));
    }

    @Test
    void administrativeWritesRequirePermissionEditGrantAndCsrf() {
        SessionCookies admin = login(ADMIN_USERNAME);

        ResponseEntity<JsonNode> withoutGrant = createFiscalYear(admin, 2028);
        assertEquals(HttpStatus.FORBIDDEN, withoutGrant.getStatusCode());
        assertEquals("EDIT_GRANT_REQUIRED", withoutGrant.getBody().path("code").asText());

        grantEditAuthorization(admin);
        ResponseEntity<JsonNode> created = createFiscalYear(admin, 2028);
        assertEquals(HttpStatus.CREATED, created.getStatusCode());
        assertEquals("OPEN", created.getBody().path("status").asText());

        ResponseEntity<JsonNode> csrfRejected = rest.exchange(
                url("/api/v1/admin/fiscal-years"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("year", 2029), admin.headersWithoutCsrf()),
                JsonNode.class);
        assertEquals(HttpStatus.FORBIDDEN, csrfRejected.getStatusCode());
        assertEquals("FORBIDDEN", csrfRejected.getBody().path("code").asText());

        SessionCookies ordinaryUser = login(USER_USERNAME);
        grantEditAuthorization(ordinaryUser);
        ResponseEntity<JsonNode> denied = rest.exchange(
                url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "code", "STOCK_UNAUTHORIZED", "labelRaw", "unauthorized", "effectiveFromYear", 2026,
                        "sortOrder", 100), ordinaryUser.headers()),
                JsonNode.class);
        assertEquals(HttpStatus.FORBIDDEN, denied.getStatusCode());
        assertEquals("FORBIDDEN", denied.getBody().path("code").asText());
    }

    @Test
    void closeSerializesWithTheYearWriteGateAndItsCheckerSeesTheCommittedDictionaryWrite() throws Exception {
        SessionCookies admin = login(ADMIN_USERNAME);
        grantEditAuthorization(admin);
        assertEquals(HttpStatus.CREATED, createFiscalYear(admin, 2028).getStatusCode());

        CountDownLatch writableLockHeld = new CountDownLatch(1);
        CountDownLatch allowWriteCommit = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> writer = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                fiscalYearService.assertWritable(2028);
                writableLockHeld.countDown();
                await(allowWriteCommit);
                jdbcTemplate.update("""
                        INSERT INTO dict_item (
                            type_code, code, label_raw, parent_code, effective_from_year, effective_to_year,
                            active, sort_order, version, created_at, created_by, updated_at, updated_by
                        ) VALUES ('BUDGET_STOCK_STATUS', 'CLOSE_RACE_PROBE', '并发校验项', NULL, 2028, NULL,
                            TRUE, 999, 0, UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                        """);
            }));
            assertTrue(writableLockHeld.await(5, TimeUnit.SECONDS));

            Future<ResponseEntity<JsonNode>> close = executor.submit(() -> rest.exchange(
                    url("/api/v1/admin/fiscal-years/2028/close"),
                    HttpMethod.POST,
                    new HttpEntity<>(Map.of("version", "0"), admin.headers()),
                    JsonNode.class));
            allowWriteCommit.countDown();
            writer.get(5, TimeUnit.SECONDS);
            ResponseEntity<JsonNode> blocked = close.get(5, TimeUnit.SECONDS);

            assertEquals(HttpStatus.CONFLICT, blocked.getStatusCode());
            assertEquals("FISCAL_YEAR_CLOSE_BLOCKED", blocked.getBody().path("code").asText());
            assertEquals("YEAR_CONCURRENT_WRITE", blocked.getBody().path("closingIssues").get(0).path("code").asText());
            assertEquals("OPEN", jdbcTemplate.queryForObject(
                    "SELECT status FROM fiscal_year WHERE fiscal_year = 2028", String.class));

            jdbcTemplate.update("DELETE FROM dict_item WHERE type_code = 'BUDGET_STOCK_STATUS' AND code = 'CLOSE_RACE_PROBE'");
            ResponseEntity<JsonNode> closed = rest.exchange(
                    url("/api/v1/admin/fiscal-years/2028/close"),
                    HttpMethod.POST,
                    new HttpEntity<>(Map.of("version", "0"), admin.headers()),
                    JsonNode.class);
            assertEquals(HttpStatus.OK, closed.getStatusCode());
            assertThrows(BusinessException.class, () -> new TransactionTemplate(transactionManager).executeWithoutResult(
                    status -> fiscalYearService.assertWritable(2028)));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void administrativeWritesRequireIdempotencyKeysAndReplayCompletedResults() {
        SessionCookies admin = login(ADMIN_USERNAME);
        grantEditAuthorization(admin);

        assertMissingIdempotencyKey(rest.exchange(url("/api/v1/admin/fiscal-years"), HttpMethod.POST,
                new HttpEntity<>(Map.of("year", 2030), admin.headersWithoutIdempotency()), JsonNode.class));
        assertMissingIdempotencyKey(rest.exchange(url("/api/v1/admin/fiscal-years/2026/close"), HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "0"), admin.headersWithoutIdempotency()), JsonNode.class));
        assertMissingIdempotencyKey(rest.exchange(url("/api/v1/admin/fiscal-years/2026/reopen"), HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "0"), admin.headersWithoutIdempotency()), JsonNode.class));
        assertMissingIdempotencyKey(rest.exchange(url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items"), HttpMethod.POST,
                new HttpEntity<>(Map.of("code", "IDEMP_DICT", "labelRaw", "first", "effectiveFromYear", 2026, "sortOrder", 97),
                        admin.headersWithoutIdempotency()), JsonNode.class));
        assertMissingIdempotencyKey(rest.exchange(url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items/STOCK_EXISTING/label"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("labelRaw", "changed", "version", "0"), admin.headersWithoutIdempotency()), JsonNode.class));
        assertMissingIdempotencyKey(rest.exchange(url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items/STOCK_EXISTING/deactivate"), HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "0"), admin.headersWithoutIdempotency()), JsonNode.class));

        ResponseEntity<JsonNode> fiscalCreated = createFiscalYear(admin, 2030, "fiscal-create-retry");
        ResponseEntity<JsonNode> fiscalReplay = createFiscalYear(admin, 2030, "fiscal-create-retry");
        assertEquals(HttpStatus.CREATED, fiscalCreated.getStatusCode());
        assertEquals(fiscalCreated.getBody(), fiscalReplay.getBody());
        ResponseEntity<JsonNode> fiscalChanged = createFiscalYear(admin, 2031, "fiscal-create-retry");
        assertEquals(HttpStatus.CONFLICT, fiscalChanged.getStatusCode());
        assertEquals("IDEMPOTENCY_KEY_REUSED", fiscalChanged.getBody().path("code").asText());

        ResponseEntity<JsonNode> closed = rest.exchange(url("/api/v1/admin/fiscal-years/2030/close"), HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "0"), withIdempotency(admin, "fiscal-close-retry")), JsonNode.class);
        ResponseEntity<JsonNode> closedReplay = rest.exchange(url("/api/v1/admin/fiscal-years/2030/close"), HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "0"), withIdempotency(admin, "fiscal-close-retry")), JsonNode.class);
        assertEquals(HttpStatus.OK, closed.getStatusCode());
        assertEquals(closed.getBody(), closedReplay.getBody());
        ResponseEntity<JsonNode> reopened = rest.exchange(url("/api/v1/admin/fiscal-years/2030/reopen"), HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "1"), withIdempotency(admin, "fiscal-reopen-retry")), JsonNode.class);
        ResponseEntity<JsonNode> reopenedReplay = rest.exchange(url("/api/v1/admin/fiscal-years/2030/reopen"), HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "1"), withIdempotency(admin, "fiscal-reopen-retry")), JsonNode.class);
        assertEquals(HttpStatus.OK, reopened.getStatusCode());
        assertEquals(reopened.getBody(), reopenedReplay.getBody());

        Map<String, Object> dictionaryCreate = Map.of("code", "IDEMP_DICT", "labelRaw", "first", "effectiveFromYear", 2030, "sortOrder", 97);
        ResponseEntity<JsonNode> dictionaryCreated = rest.exchange(url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items"), HttpMethod.POST,
                new HttpEntity<>(dictionaryCreate, withIdempotency(admin, "dictionary-create-retry")), JsonNode.class);
        ResponseEntity<JsonNode> dictionaryReplay = rest.exchange(url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items"), HttpMethod.POST,
                new HttpEntity<>(dictionaryCreate, withIdempotency(admin, "dictionary-create-retry")), JsonNode.class);
        assertEquals(HttpStatus.CREATED, dictionaryCreated.getStatusCode());
        assertEquals(dictionaryCreated.getBody(), dictionaryReplay.getBody());
        ResponseEntity<JsonNode> dictionaryChanged = rest.exchange(url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items"), HttpMethod.POST,
                new HttpEntity<>(Map.of("code", "IDEMP_DICT", "labelRaw", "changed", "effectiveFromYear", 2030, "sortOrder", 97),
                        withIdempotency(admin, "dictionary-create-retry")), JsonNode.class);
        assertEquals(HttpStatus.CONFLICT, dictionaryChanged.getStatusCode());
        assertEquals("IDEMPOTENCY_KEY_REUSED", dictionaryChanged.getBody().path("code").asText());

        ResponseEntity<JsonNode> labelUpdated = rest.exchange(url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items/IDEMP_DICT/label"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("labelRaw", "renamed", "version", "0"), withIdempotency(admin, "dictionary-label-retry")), JsonNode.class);
        ResponseEntity<JsonNode> labelReplay = rest.exchange(url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items/IDEMP_DICT/label"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("labelRaw", "renamed", "version", "0"), withIdempotency(admin, "dictionary-label-retry")), JsonNode.class);
        assertEquals(HttpStatus.OK, labelUpdated.getStatusCode());
        assertEquals(labelUpdated.getBody(), labelReplay.getBody());
        ResponseEntity<JsonNode> deactivated = rest.exchange(url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items/IDEMP_DICT/deactivate"), HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "1"), withIdempotency(admin, "dictionary-deactivate-retry")), JsonNode.class);
        ResponseEntity<JsonNode> deactivationReplay = rest.exchange(url("/api/v1/admin/dictionaries/BUDGET_STOCK_STATUS/items/IDEMP_DICT/deactivate"), HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "1"), withIdempotency(admin, "dictionary-deactivate-retry")), JsonNode.class);
        assertEquals(HttpStatus.OK, deactivated.getStatusCode());
        assertEquals(deactivated.getBody(), deactivationReplay.getBody());
    }

    @Test
    void prdCategoriesFiveSixAndSevenHaveNoInventedSecondaryChildren() {
        Integer secondaryChildren = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM dict_item child
                JOIN dict_item parent
                  ON parent.type_code = child.type_code AND parent.code = child.parent_code
                WHERE child.type_code = 'BUDGET_CATEGORY'
                  AND parent.code IN ('CAT_5_INFRASTRUCTURE_INTEGRATION', 'CAT_6_STANDARD_SOFTWARE', 'CAT_7_OFFICE_EQUIPMENT')
                """, Integer.class);

        assertEquals(0, secondaryChildren);
    }

    @Test
    void fixedBudgetCategoryCatalogRejectsNewItemsForAdministrators() {
        SessionCookies admin = login(ADMIN_USERNAME);
        grantEditAuthorization(admin);

        try {
            ResponseEntity<JsonNode> response = rest.exchange(
                    url("/api/v1/admin/dictionaries/BUDGET_CATEGORY/items"),
                    HttpMethod.POST,
                    new HttpEntity<>(Map.of(
                            "code", "CAT_GOAL04_MUST_STAY_FIXED",
                            "labelRaw", "不得写入的固定分类",
                            "effectiveFromYear", 2026,
                            "sortOrder", 999), admin.headers()),
                    JsonNode.class);

            assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, response.getStatusCode());
            assertEquals("DICTIONARY_TYPE_READ_ONLY", response.getBody().path("code").asText());
            assertEquals(0, jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM dict_item
                    WHERE type_code = 'BUDGET_CATEGORY' AND code = 'CAT_GOAL04_MUST_STAY_FIXED'
                    """, Integer.class));
        } finally {
            jdbcTemplate.update("""
                    DELETE FROM dict_item
                    WHERE type_code = 'BUDGET_CATEGORY' AND code = 'CAT_GOAL04_MUST_STAY_FIXED'
                    """);
        }
    }

    @Test
    void fixedBudgetCatalogRejectsLabelUpdatesAndDeactivationForAdministrators() {
        SessionCookies admin = login(ADMIN_USERNAME);
        grantEditAuthorization(admin);
        Map<String, Object> categoryBefore = jdbcTemplate.queryForMap("""
                SELECT label_raw, active, version FROM dict_item
                WHERE type_code = 'BUDGET_CATEGORY' AND code = 'CAT_1_OPERATIONS'
                """);
        Map<String, Object> itCategoryBefore = jdbcTemplate.queryForMap("""
                SELECT label_raw, active, version FROM dict_item
                WHERE type_code = 'BUDGET_IT_CATEGORY' AND code = 'IT_XINCHUANG_REPLACEMENT'
                """);

        try {
            ResponseEntity<JsonNode> labelUpdate = rest.exchange(
                    url("/api/v1/admin/dictionaries/BUDGET_CATEGORY/items/CAT_1_OPERATIONS/label"),
                    HttpMethod.PUT,
                    new HttpEntity<>(Map.of(
                            "labelRaw", "不得修改的固定分类",
                            "version", categoryBefore.get("version").toString()), admin.headers()),
                    JsonNode.class);
            ResponseEntity<JsonNode> deactivation = rest.exchange(
                    url("/api/v1/admin/dictionaries/BUDGET_IT_CATEGORY/items/IT_XINCHUANG_REPLACEMENT/deactivate"),
                    HttpMethod.POST,
                    new HttpEntity<>(Map.of(
                            "version", itCategoryBefore.get("version").toString()), admin.headers()),
                    JsonNode.class);

            assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, labelUpdate.getStatusCode());
            assertEquals("DICTIONARY_TYPE_READ_ONLY", labelUpdate.getBody().path("code").asText());
            assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, deactivation.getStatusCode());
            assertEquals("DICTIONARY_TYPE_READ_ONLY", deactivation.getBody().path("code").asText());
            assertEquals(categoryBefore, jdbcTemplate.queryForMap("""
                    SELECT label_raw, active, version FROM dict_item
                    WHERE type_code = 'BUDGET_CATEGORY' AND code = 'CAT_1_OPERATIONS'
                    """));
            assertEquals(itCategoryBefore, jdbcTemplate.queryForMap("""
                    SELECT label_raw, active, version FROM dict_item
                    WHERE type_code = 'BUDGET_IT_CATEGORY' AND code = 'IT_XINCHUANG_REPLACEMENT'
                    """));
        } finally {
            jdbcTemplate.update("""
                    UPDATE dict_item SET label_raw = ?, active = ?, version = ?
                    WHERE type_code = 'BUDGET_CATEGORY' AND code = 'CAT_1_OPERATIONS'
                    """, categoryBefore.get("label_raw"), categoryBefore.get("active"), categoryBefore.get("version"));
            jdbcTemplate.update("""
                    UPDATE dict_item SET label_raw = ?, active = ?, version = ?
                    WHERE type_code = 'BUDGET_IT_CATEGORY' AND code = 'IT_XINCHUANG_REPLACEMENT'
                    """, itCategoryBefore.get("label_raw"), itCategoryBefore.get("active"), itCategoryBefore.get("version"));
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for concurrent transaction");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while waiting for concurrent transaction", exception);
        }
    }

    private void assertMissingIdempotencyKey(ResponseEntity<JsonNode> response) {
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("MISSING_REQUIRED_HEADER", response.getBody().path("code").asText());
    }

    private ResponseEntity<JsonNode> createFiscalYear(SessionCookies session, int year) {
        return createFiscalYear(session, year, "fiscal-year-" + IDEMPOTENCY_SEQUENCE.incrementAndGet());
    }

    private ResponseEntity<JsonNode> createFiscalYear(SessionCookies session, int year, String idempotencyKey) {
        return rest.exchange(
                url("/api/v1/admin/fiscal-years"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("year", year), withIdempotency(session, idempotencyKey)),
                JsonNode.class);
    }

    private HttpHeaders withIdempotency(SessionCookies session, String key) {
        HttpHeaders headers = session.headers();
        headers.set("Idempotency-Key", key);
        return headers;
    }

    private SessionCookies login(String username) {
        SessionCookies csrf = csrf();
        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/auth/login"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("username", username, "password", PASSWORD), csrf.headers()),
                JsonNode.class);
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
        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/auth/edit-grant"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("password", PASSWORD), session.headers()),
                JsonNode.class);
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
        return values.stream()
                .filter(value -> value.startsWith(name + "="))
                .findFirst()
                .map(value -> value.substring(0, value.indexOf(';')))
                .orElseThrow(() -> new AssertionError("Missing cookie " + name));
    }

    record SessionCookies(String csrfCookie, String sessionCookie, String csrfToken, String csrfHeaderName) {
        HttpHeaders headers() {
            HttpHeaders headers = headersWithoutCsrf();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("Cookie", csrfCookie + (sessionCookie == null ? "" : "; " + sessionCookie));
            headers.set(csrfHeaderName, csrfToken);
            headers.set("Idempotency-Key", "dictionary-year-" + IDEMPOTENCY_SEQUENCE.incrementAndGet());
            return headers;
        }

        HttpHeaders headersWithoutIdempotency() {
            HttpHeaders headers = headers();
            headers.remove("Idempotency-Key");
            return headers;
        }

        HttpHeaders headersWithoutCsrf() {
            HttpHeaders headers = new HttpHeaders();
            if (sessionCookie != null) {
                headers.set("Cookie", sessionCookie);
            }
            return headers;
        }

        SessionCookies withSession(String session) {
            return new SessionCookies(csrfCookie, session, csrfToken, csrfHeaderName);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClosingCheckConfiguration {

        @Bean
        FiscalYearClosingCheck testFiscalYearClosingCheck(JdbcTemplate jdbcTemplate) {
            return year -> {
                if (year == 2027) {
                    return List.of(new FiscalYearClosingIssue(
                            "QUARTER_TOTAL_MISMATCH", "季度合计与年度预计支出不一致。", "budget-project-42"));
                }
                Integer concurrentWrites = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM dict_item
                        WHERE type_code = 'BUDGET_STOCK_STATUS' AND code = 'CLOSE_RACE_PROBE'
                        """, Integer.class);
                return year == 2028 && concurrentWrites != null && concurrentWrites > 0
                        ? List.of(new FiscalYearClosingIssue(
                                "YEAR_CONCURRENT_WRITE", "关闭前出现了同年度字典写入。", "CLOSE_RACE_PROBE"))
                        : List.of();
            };
        }
    }
}
