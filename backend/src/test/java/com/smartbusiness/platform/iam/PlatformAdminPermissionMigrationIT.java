package com.smartbusiness.platform.iam;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Exercises the real V10-to-V11 Flyway path against MySQL and repeats the V11 SQL for idempotence. */
@Testcontainers(disabledWithoutDocker = true)
class PlatformAdminPermissionMigrationIT {

    private static final List<String> BUSINESS_PERMISSIONS = List.of(
            "BUDGET_EDIT", "BUDGET_VIEW",
            "CONTRACT_EDIT", "CONTRACT_VIEW",
            "INCIDENT_EDIT", "INCIDENT_VIEW");

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withUsername("platform_test")
            .withPassword("platform_test_password");

    @Test
    void v11RepairsOnlyExistingPlatformAdministratorWithoutCreatingDuplicateGrants() throws SQLException {
        DataSource dataSource = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);

        migrateToV10(dataSource);
        String platformAdminRoleId = insertRole(jdbcTemplate, "PLATFORM_ADMIN", "Platform administrator");
        String ordinaryRoleId = insertRole(jdbcTemplate, "OPERATIONS_USER", "Operations user");
        int usersBefore = count(jdbcTemplate, "iam_user");
        int rolesBefore = count(jdbcTemplate, "iam_role");
        int permissionsBefore = count(jdbcTemplate, "iam_permission");
        int scopesBefore = count(jdbcTemplate, "user_data_scope");

        migrateToV11(dataSource);

        assertEquals(1, jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM flyway_schema_history
                WHERE version = '11' AND success = TRUE
                """, Integer.class));
        assertEquals(BUSINESS_PERMISSIONS, rolePermissions(jdbcTemplate, platformAdminRoleId));
        assertEquals(0, roleBusinessPermissionCount(jdbcTemplate, ordinaryRoleId));
        assertEquals(usersBefore, count(jdbcTemplate, "iam_user"));
        assertEquals(rolesBefore, count(jdbcTemplate, "iam_role"));
        assertEquals(permissionsBefore, count(jdbcTemplate, "iam_permission"));
        assertEquals(scopesBefore, count(jdbcTemplate, "user_data_scope"));

        executeV11Again(dataSource);
        executeV11Again(dataSource);

        assertEquals(BUSINESS_PERMISSIONS, rolePermissions(jdbcTemplate, platformAdminRoleId));
        assertEquals(6, roleBusinessPermissionCount(jdbcTemplate, platformAdminRoleId));
        assertEquals(0, roleBusinessPermissionCount(jdbcTemplate, ordinaryRoleId));
    }

    private void migrateToV10(DataSource dataSource) {
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("10"))
                .load()
                .migrate();
    }

    private void migrateToV11(DataSource dataSource) {
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("11"))
                .load()
                .migrate();
    }

    private String insertRole(JdbcTemplate jdbcTemplate, String roleCode, String displayName) {
        String roleId = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
                VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, roleId, roleCode, displayName);
        return roleId;
    }

    private List<String> rolePermissions(JdbcTemplate jdbcTemplate, String roleId) {
        return jdbcTemplate.queryForList("""
                SELECT p.permission_code
                FROM iam_permission p
                JOIN role_permission rp ON rp.permission_id = p.id
                WHERE rp.role_id = ?
                  AND p.permission_code IN ('BUDGET_VIEW', 'BUDGET_EDIT', 'CONTRACT_VIEW', 'CONTRACT_EDIT', 'INCIDENT_VIEW', 'INCIDENT_EDIT')
                ORDER BY p.permission_code
                """, String.class, roleId);
    }

    private int roleBusinessPermissionCount(JdbcTemplate jdbcTemplate, String roleId) {
        return jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM iam_permission p
                JOIN role_permission rp ON rp.permission_id = p.id
                WHERE rp.role_id = ?
                  AND p.permission_code IN ('BUDGET_VIEW', 'BUDGET_EDIT', 'CONTRACT_VIEW', 'CONTRACT_EDIT', 'INCIDENT_VIEW', 'INCIDENT_EDIT')
                """, Integer.class, roleId);
    }

    private int count(JdbcTemplate jdbcTemplate, String table) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private void executeV11Again(DataSource dataSource) throws SQLException {
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V11__repair_platform_admin_business_permissions.sql"));
        try (Connection connection = dataSource.getConnection()) {
            populator.populate(connection);
        }
    }
}
