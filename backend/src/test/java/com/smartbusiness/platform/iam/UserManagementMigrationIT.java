package com.smartbusiness.platform.iam;

import java.util.UUID;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Verifies that Goal 13 adds per-user report permissions without changing legacy data scope. */
@Testcontainers(disabledWithoutDocker = true)
class UserManagementMigrationIT {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withUsername("platform_test")
            .withPassword("platform_test_password");

    @Test
    void v23AddsUserReportPermissionsAndPreservesLegacyScope() {
        DataSource dataSource = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        migrate(dataSource, "16");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        String adminRoleId = insertRole(jdbc, "PLATFORM_ADMIN");
        String legacyRoleId = insertRole(jdbc, "LEGACY_MANAGER");
        String legacyUserId = insertUser(jdbc, "legacy.manager");
        String departmentId = UUID.randomUUID().toString();
        grantRole(jdbc, legacyUserId, legacyRoleId);
        grantPermission(jdbc, legacyRoleId, "BUDGET_VIEW");
        jdbc.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), legacyUserId, departmentId);

        migrate(dataSource, null);

        assertEquals(1, count(jdbc, "SELECT COUNT(*) FROM iam_permission WHERE permission_code = 'OVERVIEW_VIEW'"));
        assertEquals(1, count(jdbc, """
                SELECT COUNT(*) FROM role_permission rp
                JOIN iam_permission p ON p.id = rp.permission_id
                WHERE rp.role_id = ? AND p.permission_code = 'OVERVIEW_VIEW'
                """, adminRoleId));
        assertEquals(1, count(jdbc, "SELECT COUNT(*) FROM iam_role WHERE role_code = 'PLATFORM_USER'"));
        assertEquals(1, count(jdbc, "SELECT COUNT(*) FROM user_report_permission_profile WHERE user_id = ?", legacyUserId));
        assertEquals(1, count(jdbc, """
                SELECT COUNT(*) FROM user_report_permission urp
                JOIN iam_permission p ON p.id = urp.permission_id
                WHERE urp.user_id = ? AND p.permission_code = 'OVERVIEW_VIEW'
                """, legacyUserId));
        assertEquals(1, count(jdbc, """
                SELECT COUNT(*) FROM user_data_scope
                WHERE user_id = ? AND scope_type = 'DEPARTMENT' AND scope_target_id = ?
                """, legacyUserId, departmentId));
        assertEquals(0, count(jdbc, "SELECT version FROM iam_user WHERE id = ?", legacyUserId));
    }

    private void migrate(DataSource dataSource, String target) {
        var configuration = Flyway.configure().dataSource(dataSource).locations("classpath:db/migration");
        if (target != null) {
            configuration.target(MigrationVersion.fromVersion(target));
        }
        configuration.load().migrate();
    }

    private String insertRole(JdbcTemplate jdbc, String code) {
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
                VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, id, code, code);
        return id;
    }

    private String insertUser(JdbcTemplate jdbc, String username) {
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO iam_user (id, username, display_name, password_hash, status, created_at, updated_at)
                VALUES (?, ?, ?, '$2a$12$not-a-real-test-hash', 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, id, username, username);
        return id;
    }

    private void grantRole(JdbcTemplate jdbc, String userId, String roleId) {
        jdbc.update("INSERT INTO user_role (user_id, role_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))", userId, roleId);
    }

    private void grantPermission(JdbcTemplate jdbc, String roleId, String code) {
        String id = jdbc.queryForObject(
                "SELECT id FROM iam_permission WHERE permission_code = ?", String.class, code);
        jdbc.update("INSERT INTO role_permission (role_id, permission_id, granted_at) VALUES (?, ?, UTC_TIMESTAMP(6))", roleId, id);
    }

    private int count(JdbcTemplate jdbc, String sql, Object... arguments) {
        return jdbc.queryForObject(sql, Integer.class, arguments);
    }
}
