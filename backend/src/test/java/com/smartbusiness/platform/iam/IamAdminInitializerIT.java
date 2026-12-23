package com.smartbusiness.platform.iam;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies that an explicitly configured first administrator has the complete production permission set. */
@SpringBootTest(properties = {
        "iam.bootstrap.username=first.platform.admin",
        "iam.bootstrap.password=bootstrap-integration-password",
        "iam.bootstrap.display-name=First Platform Administrator"
})
@Testcontainers(disabledWithoutDocker = true)
class IamAdminInitializerIT {

    private static final String USERNAME = "first.platform.admin";
    private static final String PASSWORD = "bootstrap-integration-password";
    private static final List<String> EXPECTED_PERMISSIONS = List.of(
            "BUDGET_EDIT", "BUDGET_VIEW",
            "CONTRACT_EDIT", "CONTRACT_VIEW",
            "DICTIONARY_MANAGE", "IAM_ADMIN",
            "INCIDENT_EDIT", "INCIDENT_VIEW",
            "OVERVIEW_VIEW",
            "YEAR_MANAGE");

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withUsername("platform_test")
            .withPassword("platform_test_password");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void createsExactlyOnePlatformAdministratorWithAllScopeAndExactCurrentPermissions() {
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM iam_user", Integer.class));
        assertEquals(2, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM iam_role", Integer.class));

        String userId = jdbcTemplate.queryForObject("SELECT id FROM iam_user WHERE username = ?", String.class, USERNAME);
        String passwordHash = jdbcTemplate.queryForObject("SELECT password_hash FROM iam_user WHERE id = ?", String.class, userId);
        List<String> roles = jdbcTemplate.queryForList("""
                SELECT r.role_code
                FROM iam_role r
                JOIN user_role ur ON ur.role_id = r.id
                WHERE ur.user_id = ?
                ORDER BY r.role_code
                """, String.class, userId);
        List<String> permissions = jdbcTemplate.queryForList("""
                SELECT p.permission_code
                FROM iam_permission p
                JOIN role_permission rp ON rp.permission_id = p.id
                JOIN user_role ur ON ur.role_id = rp.role_id
                WHERE ur.user_id = ?
                ORDER BY p.permission_code
                """, String.class, userId);
        Integer allScopeCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM user_data_scope
                WHERE user_id = ? AND scope_type = 'ALL' AND scope_target_id IS NULL
                """, Integer.class, userId);
        Integer scopeCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_data_scope WHERE user_id = ?", Integer.class, userId);

        assertEquals(List.of("PLATFORM_ADMIN"), roles);
        assertEquals(EXPECTED_PERMISSIONS, permissions);
        assertFalse(permissions.contains("BUDGET_READ"));
        assertEquals(1, allScopeCount);
        assertEquals(1, scopeCount);
        assertFalse(PASSWORD.equals(passwordHash));
        assertTrue(passwordEncoder.matches(PASSWORD, passwordHash));
    }
}
