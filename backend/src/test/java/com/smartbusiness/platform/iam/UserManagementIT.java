package com.smartbusiness.platform.iam;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Browser-equivalent API flow for account lifecycle, immediate revocation and administrator protection. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class UserManagementIT {

    private static final UUID ADMIN_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final String ADMIN_USERNAME = "goal13.admin";
    private static final String ADMIN_PASSWORD = "goal13-admin-password";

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

    @Autowired private TestRestTemplate rest;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordEncoder passwordEncoder;
    @LocalServerPort private int port;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM SPRING_SESSION");
        jdbc.update("DELETE FROM idempotency_record");
        jdbc.update("DELETE FROM user_report_permission");
        jdbc.update("DELETE FROM user_report_permission_profile");
        jdbc.update("DELETE FROM user_data_scope");
        jdbc.update("DELETE FROM role_permission");
        jdbc.update("DELETE FROM user_role");
        jdbc.update("DELETE FROM iam_user");
        jdbc.update("DELETE FROM iam_role");
        jdbc.update("DELETE FROM iam_permission");
        jdbc.update("DELETE FROM audit_event");
        insertRole("PLATFORM_ADMIN", "平台管理员");
        insertRole("PLATFORM_USER", "普通用户");
        for (String permission : Set.of(
                "IAM_ADMIN", "BUDGET_VIEW", "BUDGET_EDIT", "CONTRACT_VIEW", "CONTRACT_EDIT",
                "INCIDENT_VIEW", "INCIDENT_EDIT", "OVERVIEW_VIEW")) {
            insertPermission(permission);
            grantRolePermission("PLATFORM_ADMIN", permission);
        }
        jdbc.update("""
                INSERT INTO iam_user (id, username, display_name, password_hash, status, version, created_at, updated_at)
                VALUES (?, ?, 'Goal 13 管理员', ?, 'ACTIVE', 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, ADMIN_ID.toString(), ADMIN_USERNAME, passwordEncoder.encode(ADMIN_PASSWORD));
        grantRole(ADMIN_ID, "PLATFORM_ADMIN");
        jdbc.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'ALL', NULL, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), ADMIN_ID.toString());
    }

    @Test
    void administratorManagesOrdinaryUserWithoutPasswordLeakAndRevocationsAreImmediate() {
        SessionCookies administrator = login(ADMIN_USERNAME, ADMIN_PASSWORD);
        grantEdit(administrator, ADMIN_PASSWORD);

        ResponseEntity<JsonNode> created = write(
                administrator,
                HttpMethod.POST,
                "/api/v1/admin/users",
                Map.of(
                        "username", "goal13.user",
                        "displayName", "Goal 13 普通用户",
                        "password", "123456",
                        "confirmPassword", "123456",
                        "permissions", List.of("BUDGET_VIEW")),
                "goal13-create");
        assertEquals(HttpStatus.CREATED, created.getStatusCode());
        assertFalse(created.getBody().toString().contains("password"));
        assertFalse(created.getBody().toString().contains("hash"));
        String userId = created.getBody().path("id").asText();
        assertEquals("普通用户", created.getBody().path("role").asText());
        assertEquals("ALL", jdbc.queryForObject(
                "SELECT scope_type FROM user_data_scope WHERE user_id = ?", String.class, userId));
        assertTrue(passwordEncoder.matches("123456", jdbc.queryForObject(
                "SELECT password_hash FROM iam_user WHERE id = ?", String.class, userId)));

        SessionCookies ordinary = login("goal13.user", "123456");
        assertEquals(HttpStatus.FORBIDDEN, rest.exchange(
                url("/api/v1/admin/users"), HttpMethod.GET,
                new HttpEntity<>(ordinary.headersWithoutCsrf()), JsonNode.class).getStatusCode());

        ResponseEntity<JsonNode> updated = write(
                administrator,
                HttpMethod.PATCH,
                "/api/v1/admin/users/" + userId,
                Map.of("displayName", "权限已更新", "permissions", List.of("CONTRACT_VIEW", "CONTRACT_EDIT", "OVERVIEW_VIEW"),
                        "version", created.getBody().path("version").asText()),
                "goal13-update");
        assertEquals(HttpStatus.OK, updated.getStatusCode());
        ResponseEntity<JsonNode> refreshedSession = rest.exchange(
                url("/api/v1/auth/me"), HttpMethod.GET,
                new HttpEntity<>(ordinary.headersWithoutCsrf()), JsonNode.class);
        assertEquals(Set.of("CONTRACT_EDIT", "CONTRACT_VIEW", "OVERVIEW_VIEW"),
                toStringSet(refreshedSession.getBody().path("permissions")));

        ResponseEntity<JsonNode> reset = write(
                administrator,
                HttpMethod.POST,
                "/api/v1/admin/users/" + userId + "/reset-password",
                Map.of("password", "654321", "confirmPassword", "654321",
                        "version", updated.getBody().path("version").asText()),
                "goal13-reset");
        assertEquals(HttpStatus.OK, reset.getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, rest.exchange(
                url("/api/v1/auth/me"), HttpMethod.GET,
                new HttpEntity<>(ordinary.headersWithoutCsrf()), JsonNode.class).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, loginResponse("goal13.user", "123456").getStatusCode());
        SessionCookies replacementSession = login("goal13.user", "654321");

        ResponseEntity<JsonNode> deleted = write(
                administrator,
                HttpMethod.DELETE,
                "/api/v1/admin/users/" + userId + "?version=" + reset.getBody().path("version").asText(),
                null,
                "goal13-delete");
        assertEquals(HttpStatus.OK, deleted.getStatusCode());
        assertEquals("DISABLED", jdbc.queryForObject("SELECT status FROM iam_user WHERE id = ?", String.class, userId));
        assertEquals(HttpStatus.UNAUTHORIZED, rest.exchange(
                url("/api/v1/auth/me"), HttpMethod.GET,
                new HttpEntity<>(replacementSession.headersWithoutCsrf()), JsonNode.class).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, loginResponse("goal13.user", "654321").getStatusCode());
        assertEquals(4, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_event
                WHERE entity_type = 'iam-user' AND entity_id = ?
                  AND action IN ('USER_CREATED', 'USER_UPDATED', 'USER_PASSWORD_RESET', 'USER_DELETED')
                """, Integer.class, userId));

        ResponseEntity<JsonNode> protectedAdmin = write(
                administrator,
                HttpMethod.DELETE,
                "/api/v1/admin/users/" + ADMIN_ID + "?version=0",
                null,
                "goal13-admin-delete");
        assertEquals(HttpStatus.FORBIDDEN, protectedAdmin.getStatusCode());
        assertEquals("ADMIN_USER_PROTECTED", protectedAdmin.getBody().path("code").asText());
    }

    @Test
    void duplicateUsernameAndAdministrativePermissionElevationAreRejected() {
        SessionCookies administrator = login(ADMIN_USERNAME, ADMIN_PASSWORD);
        grantEdit(administrator, ADMIN_PASSWORD);
        Map<String, Object> valid = Map.of(
                "username", "duplicate.user",
                "displayName", "重复账号",
                "password", "ordinary-password",
                "confirmPassword", "ordinary-password",
                "permissions", List.of("OVERVIEW_VIEW"));

        assertEquals(HttpStatus.CREATED, write(
                administrator, HttpMethod.POST, "/api/v1/admin/users", valid, "goal13-duplicate-first").getStatusCode());
        ResponseEntity<JsonNode> duplicate = write(
                administrator, HttpMethod.POST, "/api/v1/admin/users", valid, "goal13-duplicate-second");
        assertEquals(HttpStatus.CONFLICT, duplicate.getStatusCode());
        assertEquals("USERNAME_EXISTS", duplicate.getBody().path("code").asText());

        ResponseEntity<JsonNode> elevation = write(
                administrator,
                HttpMethod.POST,
                "/api/v1/admin/users",
                Map.of(
                        "username", "elevation.user",
                        "displayName", "越权账号",
                        "password", "ordinary-password",
                        "confirmPassword", "ordinary-password",
                        "permissions", List.of("IAM_ADMIN")),
                "goal13-elevation");
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, elevation.getStatusCode());
        assertEquals("REPORT_PERMISSION_INVALID", elevation.getBody().path("code").asText());
    }

    @Test
    void userListingUsesServerPaginationAndTreatsLikeCharactersLiterally() {
        for (int index = 1; index <= 21; index++) {
            insertOrdinaryUser("paged.user." + index, "分页用户 " + index);
        }
        insertOrdinaryUser("literal.percent", "完成率 5%");
        insertOrdinaryUser("literal.percent.decoy", "完成率 50");
        insertOrdinaryUser("literal.underscore", "版本_A");
        insertOrdinaryUser("literal.underscore.decoy", "版本XA");
        SessionCookies administrator = login(ADMIN_USERNAME, ADMIN_PASSWORD);

        ResponseEntity<JsonNode> firstPage = rest.exchange(
                url("/api/v1/admin/users?keyword=paged&page=1&pageSize=20"),
                HttpMethod.GET,
                new HttpEntity<>(administrator.headersWithoutCsrf()),
                JsonNode.class);
        ResponseEntity<JsonNode> secondPage = rest.exchange(
                url("/api/v1/admin/users?keyword=paged&page=2&pageSize=20"),
                HttpMethod.GET,
                new HttpEntity<>(administrator.headersWithoutCsrf()),
                JsonNode.class);
        ResponseEntity<JsonNode> literalPercent = rest.exchange(
                java.net.URI.create(url("/api/v1/admin/users?keyword=%25&page=1&pageSize=20")),
                HttpMethod.GET,
                new HttpEntity<>(administrator.headersWithoutCsrf()),
                JsonNode.class);
        ResponseEntity<JsonNode> literalUnderscore = rest.exchange(
                url("/api/v1/admin/users?keyword=_&page=1&pageSize=20"),
                HttpMethod.GET,
                new HttpEntity<>(administrator.headersWithoutCsrf()),
                JsonNode.class);

        assertEquals(HttpStatus.OK, firstPage.getStatusCode());
        assertEquals(21, firstPage.getBody().path("total").asInt());
        assertEquals(20, firstPage.getBody().path("items").size());
        assertTrue(firstPage.getBody().path("hasNext").asBoolean());
        assertEquals(1, secondPage.getBody().path("items").size());
        assertFalse(secondPage.getBody().path("hasNext").asBoolean());
        assertEquals(1, literalPercent.getBody().path("total").asInt());
        assertEquals("literal.percent", literalPercent.getBody().path("items").get(0).path("username").asText());
        assertEquals(1, literalUnderscore.getBody().path("total").asInt());
        assertEquals("literal.underscore", literalUnderscore.getBody().path("items").get(0).path("username").asText());
    }

    @Test
    void administrativeWritesRequireBothEditGrantAndAllDataScope() {
        SessionCookies administrator = login(ADMIN_USERNAME, ADMIN_PASSWORD);
        Map<String, Object> request = Map.of(
                "username", "guarded.user",
                "displayName", "受保护用户",
                "password", "ordinary-password",
                "confirmPassword", "ordinary-password",
                "permissions", List.of("BUDGET_VIEW"));

        assertEquals(HttpStatus.FORBIDDEN, write(
                administrator, HttpMethod.POST, "/api/v1/admin/users", request, "goal13-no-grant").getStatusCode());

        grantEdit(administrator, ADMIN_PASSWORD);
        jdbc.update("""
                UPDATE user_data_scope
                SET scope_type = 'DEPARTMENT', scope_target_id = ?
                WHERE user_id = ?
                """, UUID.randomUUID().toString(), ADMIN_ID.toString());

        assertEquals(HttpStatus.FORBIDDEN, write(
                administrator, HttpMethod.POST, "/api/v1/admin/users", request, "goal13-limited-scope").getStatusCode());
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM iam_user WHERE username = 'guarded.user'", Integer.class));
    }

    private void insertRole(String code, String name) {
        jdbc.update("""
                INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
                VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), code, name);
    }

    private void insertPermission(String code) {
        jdbc.update("""
                INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
                VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), code, code);
    }

    private void grantRolePermission(String roleCode, String permission) {
        jdbc.update("""
                INSERT INTO role_permission (role_id, permission_id, granted_at)
                SELECT r.id, p.id, UTC_TIMESTAMP(6) FROM iam_role r JOIN iam_permission p
                WHERE r.role_code = ? AND p.permission_code = ?
                """, roleCode, permission);
    }

    private void grantRole(UUID userId, String roleCode) {
        jdbc.update("""
                INSERT INTO user_role (user_id, role_id, granted_at)
                SELECT ?, id, UTC_TIMESTAMP(6) FROM iam_role WHERE role_code = ?
                """, userId.toString(), roleCode);
    }

    private void insertOrdinaryUser(String username, String displayName) {
        UUID userId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO iam_user (id, username, display_name, password_hash, status, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, userId.toString(), username, displayName, passwordEncoder.encode("ordinary-password"));
        grantRole(userId, "PLATFORM_USER");
        jdbc.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'ALL', NULL, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), userId.toString());
    }

    private SessionCookies login(String username, String password) {
        ResponseEntity<JsonNode> response = loginResponse(username, password);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        SessionCookies csrf = lastCsrf;
        return csrf.withSession(cookie(response.getHeaders(), "SESSION"));
    }

    private SessionCookies lastCsrf;

    private ResponseEntity<JsonNode> loginResponse(String username, String password) {
        SessionCookies csrf = csrf();
        lastCsrf = csrf;
        return rest.exchange(
                url("/api/v1/auth/login"), HttpMethod.POST,
                new HttpEntity<>(Map.of("username", username, "password", password), csrf.headers()), JsonNode.class);
    }

    private void grantEdit(SessionCookies session, String password) {
        assertEquals(HttpStatus.OK, rest.exchange(
                url("/api/v1/auth/edit-grant"), HttpMethod.POST,
                new HttpEntity<>(Map.of("password", password), session.headers()), JsonNode.class).getStatusCode());
    }

    private ResponseEntity<JsonNode> write(
            SessionCookies session, HttpMethod method, String path, Object body, String idempotencyKey) {
        HttpHeaders headers = session.headers();
        headers.set("Idempotency-Key", idempotencyKey);
        return rest.exchange(url(path), method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private SessionCookies csrf() {
        ResponseEntity<JsonNode> response = rest.getForEntity(url("/api/v1/auth/csrf"), JsonNode.class);
        return new SessionCookies(cookie(response.getHeaders(), "XSRF-TOKEN"), null,
                response.getBody().path("token").asText(), response.getBody().path("headerName").asText());
    }

    private String url(String path) { return "http://localhost:" + port + path; }

    private Set<String> toStringSet(JsonNode array) {
        java.util.HashSet<String> values = new java.util.HashSet<>();
        array.forEach(value -> values.add(value.asText()));
        return Set.copyOf(values);
    }

    private static String cookie(HttpHeaders headers, String name) {
        return headers.getOrEmpty(HttpHeaders.SET_COOKIE).stream()
                .filter(value -> value.startsWith(name + "="))
                .findFirst()
                .map(value -> value.substring(0, value.indexOf(';')))
                .orElseThrow();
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
            if (sessionCookie != null) headers.set("Cookie", sessionCookie);
            return headers;
        }

        SessionCookies withSession(String session) {
            return new SessionCookies(csrfCookie, session, csrfToken, csrfHeaderName);
        }
    }
}
