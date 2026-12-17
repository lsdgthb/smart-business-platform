package com.smartbusiness.platform.iam;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.iam.authorization.DataScopeResource;
import com.smartbusiness.platform.iam.authorization.RequirePermission;
import com.smartbusiness.platform.iam.key.ApiKeyService;
import com.smartbusiness.platform.iam.key.IssuedApiKey;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the actual security filter chain, JDBC session persistence, permission aspect, and
 * server-derived data scope against MySQL. Test-only routes invoke production authorization code.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(IamSecurityIT.TestRoutes.class)
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class IamSecurityIT {

    private static final UUID MANAGER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID DEPARTMENT_A = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID DEPARTMENT_B = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final String USERNAME = "manager.case-sensitive";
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
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private MutableClock clock;

    @Autowired
    private ApiKeyService apiKeyService;

    @LocalServerPort
    private int port;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM api_key");
        jdbcTemplate.update("DELETE FROM api_client");
        jdbcTemplate.update("DELETE FROM user_data_scope");
        jdbcTemplate.update("DELETE FROM role_permission");
        jdbcTemplate.update("DELETE FROM user_role");
        jdbcTemplate.update("DELETE FROM iam_permission");
        jdbcTemplate.update("DELETE FROM iam_role");
        jdbcTemplate.update("DELETE FROM iam_user");
        jdbcTemplate.update("DELETE FROM audit_event");
        clock.set(Instant.parse("2026-12-08T00:00:00Z"));
        insertManager(Set.of("BUDGET_READ", "BUDGET_EDIT"));
    }

    @Test
    void anonymousRequestGetsRfc9457AuthenticationProblemWithRequestId() {
        ResponseEntity<JsonNode> response = rest.getForEntity(url("/api/v1/test-security/departments/" + DEPARTMENT_A), JsonNode.class);

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        assertEquals("AUTH_REQUIRED", response.getBody().path("code").asText());
        assertFalse(response.getBody().path("requestId").asText().isBlank());
        assertEquals(response.getHeaders().getFirst("X-Request-Id"), response.getBody().path("requestId").asText());
    }

    @Test
    void cookieWritesRequireCsrfAndLoginDoesNotRevealCredentials() {
        HttpHeaders headers = jsonHeaders();
        ResponseEntity<JsonNode> rejected = rest.exchange(
                url("/api/v1/auth/login"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("username", USERNAME, "password", PASSWORD), headers),
                JsonNode.class);

        assertEquals(HttpStatus.FORBIDDEN, rejected.getStatusCode());
        assertEquals("FORBIDDEN", rejected.getBody().path("code").asText());

        SessionCookies csrf = csrf();
        ResponseEntity<JsonNode> wrongPassword = rest.exchange(
                url("/api/v1/auth/login"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("username", USERNAME, "password", "not-the-password"), csrf.headers()),
                JsonNode.class);

        assertEquals(HttpStatus.UNAUTHORIZED, wrongPassword.getStatusCode());
        assertEquals("AUTH_REQUIRED", wrongPassword.getBody().path("code").asText());
        assertFalse(wrongPassword.getBody().toString().contains("not-the-password"));
        assertFalse(wrongPassword.getBody().toString().contains(USERNAME));
    }

    @Test
    void managerCannotReadAnotherDepartmentsRecord() {
        SessionCookies session = login();

        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/test-security/departments/" + DEPARTMENT_B),
                HttpMethod.GET,
                new HttpEntity<>(session.headersWithoutCsrf()),
                JsonNode.class);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertEquals("FORBIDDEN", response.getBody().path("code").asText());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_event WHERE action = 'DATA_SCOPE_DENIED'", Integer.class));
    }

    @Test
    void permissionAnnotationAndEditGrantAreEnforcedAndExpiredServerSide() {
        SessionCookies session = login();

        ResponseEntity<JsonNode> withoutGrant = write(session);
        assertEquals(HttpStatus.FORBIDDEN, withoutGrant.getStatusCode());
        assertEquals("EDIT_GRANT_REQUIRED", withoutGrant.getBody().path("code").asText());

        ResponseEntity<JsonNode> grant = rest.exchange(
                url("/api/v1/auth/edit-grant"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("password", PASSWORD), session.headers()),
                JsonNode.class);
        assertEquals(HttpStatus.OK, grant.getStatusCode());
        assertTrue(grant.getBody().path("expiresAt").asText().startsWith("2026-12-08T00:30"));

        assertEquals(HttpStatus.NO_CONTENT, write(session).getStatusCode());

        clock.advance(Duration.ofMinutes(31));
        ResponseEntity<JsonNode> expired = write(session);
        assertEquals(HttpStatus.FORBIDDEN, expired.getStatusCode());
        assertEquals("EDIT_GRANT_REQUIRED", expired.getBody().path("code").asText());
    }

    @Test
    void permissionAspectRejectsMissingPermissionEvenWhenScopeAllowsAccess() {
        replaceManagerPermissions(Set.of("BUDGET_EDIT"));
        SessionCookies session = login();

        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/test-security/departments/" + DEPARTMENT_A),
                HttpMethod.GET,
                new HttpEntity<>(session.headersWithoutCsrf()),
                JsonNode.class);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertEquals("FORBIDDEN", response.getBody().path("code").asText());
    }

    @Test
    void loginRateLimitReturnsStableTooManyRequestsProblem() {
        SessionCookies csrf = csrf();
        ResponseEntity<JsonNode> response = null;
        for (int attempt = 0; attempt < 6; attempt++) {
            response = rest.exchange(
                    url("/api/v1/auth/login"),
                    HttpMethod.POST,
                    new HttpEntity<>(Map.of("username", "rate-limited-unknown-user", "password", "wrong"), csrf.headers()),
                    JsonNode.class);
        }

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, response.getStatusCode());
        assertEquals("RATE_LIMITED", response.getBody().path("code").asText());
    }

    @Test
    void activeCookieSessionImmediatelyUsesRevokedPermissionsAndScopeAndRejectsDisabledUser() {
        SessionCookies session = login();
        ResponseEntity<JsonNode> grant = rest.exchange(
                url("/api/v1/auth/edit-grant"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("password", PASSWORD), session.headers()),
                JsonNode.class);
        assertEquals(HttpStatus.OK, grant.getStatusCode());
        assertEquals(HttpStatus.NO_CONTENT, write(session).getStatusCode());

        replaceManagerPermissions(Set.of("BUDGET_READ"));
        ResponseEntity<JsonNode> permissionRevoked = write(session);
        assertEquals(HttpStatus.FORBIDDEN, permissionRevoked.getStatusCode());
        assertEquals("FORBIDDEN", permissionRevoked.getBody().path("code").asText());

        moveManagerScopeTo(DEPARTMENT_B);
        ResponseEntity<JsonNode> scopeReduced = rest.exchange(
                url("/api/v1/test-security/departments/" + DEPARTMENT_A),
                HttpMethod.GET,
                new HttpEntity<>(session.headersWithoutCsrf()),
                JsonNode.class);
        assertEquals(HttpStatus.FORBIDDEN, scopeReduced.getStatusCode());
        assertEquals("FORBIDDEN", scopeReduced.getBody().path("code").asText());

        jdbcTemplate.update("UPDATE iam_user SET status = 'DISABLED' WHERE id = ?", MANAGER_ID.toString());
        ResponseEntity<JsonNode> disabled = rest.exchange(
                url("/api/v1/auth/me"),
                HttpMethod.GET,
                new HttpEntity<>(session.headersWithoutCsrf()),
                JsonNode.class);
        assertEquals(HttpStatus.UNAUTHORIZED, disabled.getStatusCode());
        assertEquals("AUTH_REQUIRED", disabled.getBody().path("code").asText());
    }

    @Test
    void rawApiKeyNeverPersistsInDatabaseOrAuditMetadata() {
        UUID clientId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
        jdbcTemplate.update("""
                INSERT INTO api_client (id, client_name, status, created_at, updated_at)
                VALUES (?, ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, clientId.toString(), "integration-client");

        IssuedApiKey issued = apiKeyService.issue(clientId, Set.of("budget:read"), Instant.parse("2027-01-01T00:00:00Z"));
        String stored = jdbcTemplate.queryForObject(
                "SELECT CONCAT(prefix, ':', secret_hash, ':', scopes_json) FROM api_key WHERE id = ?",
                String.class,
                issued.id().toString());
        String audit = jdbcTemplate.queryForObject(
                "SELECT metadata_json FROM audit_event WHERE entity_type = 'api-key' AND entity_id = ?",
                String.class,
                issued.id().toString());

        assertFalse(stored.contains(issued.value()));
        assertFalse(audit.contains(issued.value()));
        assertNotEquals(issued.value(), issued.prefix());
        assertTrue(issued.value().startsWith(issued.prefix()));
    }

    private SessionCookies login() {
        SessionCookies csrf = csrf();
        ResponseEntity<JsonNode> response = rest.exchange(
                url("/api/v1/auth/login"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("username", USERNAME, "password", PASSWORD), csrf.headers()),
                JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return csrf.withSession(cookie(response.getHeaders(), "SESSION"));
    }

    private SessionCookies csrf() {
        ResponseEntity<JsonNode> response = rest.getForEntity(url("/api/v1/auth/csrf"), JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return new SessionCookies(cookie(response.getHeaders(), "XSRF-TOKEN"), null, response.getBody().path("token").asText(),
                response.getBody().path("headerName").asText());
    }

    private ResponseEntity<JsonNode> write(SessionCookies session) {
        return rest.exchange(
                url("/api/v1/test-security/departments/" + DEPARTMENT_A + "/budget"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of(), session.headers()),
                JsonNode.class);
    }

    private void insertManager(Set<String> permissions) {
        jdbcTemplate.update("""
                INSERT INTO iam_user (id, username, display_name, password_hash, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, MANAGER_ID.toString(), USERNAME, "Department manager", passwordEncoder.encode(PASSWORD));
        jdbcTemplate.update("""
                INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
                VALUES (?, 'MANAGER', 'Manager', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString());
        String roleId = jdbcTemplate.queryForObject("SELECT id FROM iam_role WHERE role_code = 'MANAGER'", String.class);
        jdbcTemplate.update("INSERT INTO user_role (user_id, role_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
                MANAGER_ID.toString(), roleId);
        for (String permission : permissions) {
            String permissionId = UUID.randomUUID().toString();
            jdbcTemplate.update("""
                    INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
                    VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                    """, permissionId, permission, permission);
            jdbcTemplate.update("INSERT INTO role_permission (role_id, permission_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
                    roleId, permissionId);
        }
        jdbcTemplate.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), MANAGER_ID.toString(), DEPARTMENT_A.toString());
    }

    private void replaceManagerPermissions(Set<String> permissions) {
        jdbcTemplate.update("DELETE FROM role_permission");
        jdbcTemplate.update("DELETE FROM iam_permission");
        String roleId = jdbcTemplate.queryForObject("SELECT id FROM iam_role WHERE role_code = 'MANAGER'", String.class);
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

    private void moveManagerScopeTo(UUID departmentId) {
        jdbcTemplate.update("DELETE FROM user_data_scope WHERE user_id = ?", MANAGER_ID.toString());
        jdbcTemplate.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), MANAGER_ID.toString(), departmentId.toString());
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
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
    static class TestRoutes {

        @Bean
        @Primary
        MutableClock mutableClock() {
            return new MutableClock(Instant.parse("2026-12-08T00:00:00Z"));
        }

        @Bean
        ProtectedOperations protectedOperations(AuthorizationGuard authorizationGuard) {
            return new ProtectedOperations(authorizationGuard);
        }

        @Bean
        TestSecurityController testSecurityController(ProtectedOperations protectedOperations) {
            return new TestSecurityController(protectedOperations);
        }
    }

    static class ProtectedOperations {
        private final AuthorizationGuard authorizationGuard;

        ProtectedOperations(AuthorizationGuard authorizationGuard) {
            this.authorizationGuard = authorizationGuard;
        }

        @RequirePermission("BUDGET_READ")
        public void read(UUID departmentId) {
            authorizationGuard.requireScope(new DataScopeResource(departmentId, null, null));
        }

        @RequirePermission("BUDGET_EDIT")
        public void write(UUID departmentId) {
            authorizationGuard.requireWrite("BUDGET_EDIT", new DataScopeResource(departmentId, null, null));
        }
    }

    @RestController
    static final class TestSecurityController {
        private final ProtectedOperations protectedOperations;

        TestSecurityController(ProtectedOperations protectedOperations) {
            this.protectedOperations = protectedOperations;
        }

        @GetMapping("/api/v1/test-security/departments/{departmentId}")
        Map<String, String> read(@PathVariable UUID departmentId) {
            protectedOperations.read(departmentId);
            return Map.of("departmentId", departmentId.toString());
        }

        @PostMapping("/api/v1/test-security/departments/{departmentId}/budget")
        ResponseEntity<Void> write(@PathVariable UUID departmentId) {
            protectedOperations.write(departmentId);
            return ResponseEntity.noContent().build();
        }
    }

    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void set(Instant instant) {
            current.set(instant);
        }

        void advance(Duration duration) {
            current.updateAndGet(now -> now.plus(duration));
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
