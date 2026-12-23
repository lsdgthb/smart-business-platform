package com.smartbusiness.platform.e2e;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.testcontainers.containers.MySQLContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class E2eFixtureInitializerPersistenceTest {

    private static final String CONTRACT_ID = "a2a00000-0000-4000-8000-000000000021";
    private static final String UNRELATED_PROJECT_ID = "90000000-0000-4000-8000-000000000091";
    private static final String UNRELATED_DETAIL_ID = "90000000-0000-4000-8000-000000000092";
    private static final String UNRELATED_SOURCE_ID = "90000000-0000-4000-8000-000000000093";
    private static final String RELATED_ALLOCATION_ID = "90000000-0000-4000-8000-000000000094";
    private static final String UNRELATED_ACTIVE_ALLOCATION_ID = "90000000-0000-4000-8000-000000000095";
    private static final String UNRELATED_INACTIVE_ALLOCATION_ID = "90000000-0000-4000-8000-000000000096";
    private static final UUID ALLOWED_DEPARTMENT = UUID.fromString("a2a00000-0000-4000-8000-000000000001");

    @Test
    void reseedPreservesClosedYearsReconcilesEffectivePermissionsAndRepairsVersionedFactsOnce() {
        String externalJdbcUrl = System.getenv("E2E_FIXTURE_TEST_JDBC_URL");
        if (externalJdbcUrl != null && !externalJdbcUrl.isBlank()) {
            verifyPersistence(new DriverManagerDataSource(
                    externalJdbcUrl,
                    System.getenv("E2E_FIXTURE_TEST_USERNAME"),
                    System.getenv("E2E_FIXTURE_TEST_PASSWORD")));
            return;
        }
        try (var mysql = new MySQLContainer<>("mysql:8.4")
                .withUsername("platform_test")
                .withPassword("platform_test_password")) {
            mysql.start();
            verifyPersistence(new DriverManagerDataSource(
                    mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword()));
        }
    }

    private static void verifyPersistence(DataSource dataSource) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()", Integer.class));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();

        E2eFixtureInitializer.E2eFixtureSeeder seeder = new E2eFixtureInitializer.E2eFixtureSeeder(
                jdbc, PasswordEncoderFactories.createDelegatingPasswordEncoder(), null, null);

        jdbc.update("""
                UPDATE fiscal_year
                SET status = 'CLOSED', version = 7, updated_at = UTC_TIMESTAMP(6), updated_by = 'test'
                WHERE fiscal_year = 2026
                """);
        seeder.ensureYear(2026);
        seeder.ensureYear(2027);
        assertYearState(jdbc, 2026, "CLOSED", 7L);
        assertYearState(jdbc, 2027, "OPEN", 0L);

        verifyExactEffectivePermissions(jdbc, seeder);
        insertContract(jdbc);
        seeder.seedPaymentAllocationFixtures();
        insertAllocationCoverageRows(jdbc);

        seeder.seedPaymentAllocationFixtures();
        assertAllocationState(jdbc, RELATED_ALLOCATION_ID, false, 4L, 30000L);
        assertAllocationState(jdbc, UNRELATED_ACTIVE_ALLOCATION_ID, true, 5L, 12000L);
        assertAllocationState(jdbc, UNRELATED_INACTIVE_ALLOCATION_ID, false, 7L, 8000L);

        seeder.seedPaymentAllocationFixtures();
        assertAllocationState(jdbc, RELATED_ALLOCATION_ID, false, 4L, 30000L);
        assertAllocationState(jdbc, UNRELATED_ACTIVE_ALLOCATION_ID, true, 5L, 12000L);
        assertAllocationState(jdbc, UNRELATED_INACTIVE_ALLOCATION_ID, false, 7L, 8000L);

        long projectVersion = version(jdbc, "budget_project",
                E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_BUDGET_ALPHA.toString());
        long sourceVersion = version(jdbc, "contract_execution_line",
                E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_EXECUTION_LINE.toString());
        long targetVersion = version(jdbc, "budget_contract_detail",
                E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_TARGET_ALPHA.toString());
        damageVersionedFixtureFacts(jdbc);

        seeder.seedPaymentAllocationFixtures();
        assertEquals(projectVersion + 1, version(jdbc, "budget_project",
                E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_BUDGET_ALPHA.toString()));
        assertEquals(sourceVersion + 1, version(jdbc, "contract_execution_line",
                E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_EXECUTION_LINE.toString()));
        assertEquals(targetVersion + 1, version(jdbc, "budget_contract_detail",
                E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_TARGET_ALPHA.toString()));
        assertRepairedFixtureFacts(jdbc);

        Map<String, Long> repairedVersions = fixtureVersions(jdbc);
        seeder.seedPaymentAllocationFixtures();
        assertEquals(repairedVersions, fixtureVersions(jdbc));
        assertRepairedFixtureFacts(jdbc);
    }

    private static void verifyExactEffectivePermissions(
            JdbcTemplate jdbc, E2eFixtureInitializer.E2eFixtureSeeder seeder) {
        Set<String> restrictedPermissions = E2eFixtureInitializer.E2eFixtureSeeder.permissionsFor("restricted");
        seeder.ensureUser("restricted", "fixture-restricted", "fixture-password",
                restrictedPermissions, ALLOWED_DEPARTMENT);
        String userId = jdbc.queryForObject(
                "SELECT id FROM iam_user WHERE username = 'fixture-restricted'", String.class);
        String dedicatedRoleId = jdbc.queryForObject(
                "SELECT id FROM iam_role WHERE role_code = 'E2E_RESTRICTED_ROLE'", String.class);

        String staleRoleId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
                VALUES (?, 'E2E_STALE_EDIT_ROLE', 'stale edit role', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, staleRoleId);
        jdbc.update("""
                INSERT INTO role_permission (role_id, permission_id, granted_at)
                SELECT ?, id, UTC_TIMESTAMP(6) FROM iam_permission WHERE permission_code = 'BUDGET_EDIT'
                """, staleRoleId);
        jdbc.update("""
                INSERT INTO user_role (user_id, role_id, granted_at)
                VALUES (?, ?, UTC_TIMESTAMP(6))
                """, userId, staleRoleId);
        jdbc.update("""
                INSERT INTO role_permission (role_id, permission_id, granted_at)
                SELECT ?, id, UTC_TIMESTAMP(6) FROM iam_permission WHERE permission_code = 'BUDGET_EDIT'
                """, dedicatedRoleId);

        seeder.ensureUser("restricted", "fixture-restricted", "fixture-password",
                restrictedPermissions, ALLOWED_DEPARTMENT);

        assertEquals(List.of("E2E_RESTRICTED_ROLE"), jdbc.queryForList("""
                SELECT r.role_code
                FROM user_role ur
                JOIN iam_role r ON r.id = ur.role_id
                WHERE ur.user_id = ?
                ORDER BY r.role_code
                """, String.class, userId));
        assertEquals(List.of("BUDGET_VIEW", "CONTRACT_VIEW", "INCIDENT_VIEW", "OVERVIEW_VIEW"), jdbc.queryForList("""
                SELECT DISTINCT p.permission_code
                FROM user_role ur
                JOIN role_permission rp ON rp.role_id = ur.role_id
                JOIN iam_permission p ON p.id = rp.permission_id
                WHERE ur.user_id = ?
                ORDER BY p.permission_code
                """, String.class, userId));
    }

    private static void assertYearState(JdbcTemplate jdbc, int year, String status, long version) {
        Map<String, Object> state = jdbc.queryForMap(
                "SELECT status, version FROM fiscal_year WHERE fiscal_year = ?", year);
        assertEquals(status, state.get("status"));
        assertEquals(version, ((Number) state.get("version")).longValue());
    }

    private static void insertContract(JdbcTemplate jdbc) {
        jdbc.update("""
                INSERT INTO contract (
                    id, fiscal_year, contract_number_raw, contract_number_normalized, name, active,
                    department_id, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, 'E2E-CONTRACT-2026', 'E2E-CONTRACT-2026', 'E2E fixture contract', TRUE,
                    ?, 0, UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, CONTRACT_ID, ALLOWED_DEPARTMENT.toString());
    }

    private static void insertAllocationCoverageRows(JdbcTemplate jdbc) {
        jdbc.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, project_name, primary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                    quarter_three_total_cents, quarter_four_total_cents, active, model_version, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, 'unrelated project', 'CAT_1_OPERATIONS',
                    100000, 100000, 0, 0, 0, TRUE, 'DETAIL', 0,
                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, UNRELATED_PROJECT_ID);
        jdbc.update("""
                INSERT INTO budget_contract_detail (
                    id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,
                    payment_status_code, payment_date, payment_amount_cents, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 2026, ?, 'PAID', '2026-06-15', 100000, TRUE, 0,
                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, UNRELATED_DETAIL_ID, UNRELATED_PROJECT_ID, CONTRACT_ID);
        jdbc.update("""
                INSERT INTO contract_execution_line (
                    id, contract_id, sort_order, payment_status, actual_payment_date,
                    payment_amount_cents, active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, 7000, 'PAID', '2026-06-15', 100000, TRUE, 0,
                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, UNRELATED_SOURCE_ID, CONTRACT_ID);
        insertAllocation(jdbc, RELATED_ALLOCATION_ID,
                E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_TARGET_ALPHA.toString(),
                E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_EXECUTION_LINE.toString(), 30000L, true, 3L);
        insertAllocation(jdbc, UNRELATED_ACTIVE_ALLOCATION_ID,
                UNRELATED_DETAIL_ID, UNRELATED_SOURCE_ID, 12000L, true, 5L);
        insertAllocation(jdbc, UNRELATED_INACTIVE_ALLOCATION_ID,
                UNRELATED_DETAIL_ID, UNRELATED_SOURCE_ID, 8000L, false, 7L);
    }

    private static void insertAllocation(
            JdbcTemplate jdbc, String id, String detailId, String sourceId,
            long amountCents, boolean active, long version) {
        jdbc.update("""
                INSERT INTO contract_payment_allocation (
                    id, fiscal_year, budget_monthly_detail_id, budget_contract_detail_id,
                    legacy_monthly_detail_id, target_model, execution_line_id, allocation_amount_cents,
                    active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, NULL, ?, NULL, 'CONTRACT_DETAIL', ?, ?, ?, ?,
                    UTC_TIMESTAMP(6), 'test', UTC_TIMESTAMP(6), 'test')
                """, id, detailId, sourceId, amountCents, active, version);
    }

    private static void assertAllocationState(
            JdbcTemplate jdbc, String id, boolean active, long version, long amountCents) {
        Map<String, Object> state = jdbc.queryForMap("""
                SELECT active, version, allocation_amount_cents
                FROM contract_payment_allocation WHERE id = ?
                """, id);
        assertEquals(active, state.get("active"));
        assertEquals(version, ((Number) state.get("version")).longValue());
        assertEquals(amountCents, ((Number) state.get("allocation_amount_cents")).longValue());
    }

    private static void damageVersionedFixtureFacts(JdbcTemplate jdbc) {
        jdbc.update("""
                UPDATE budget_project
                SET project_name = 'damaged', annual_expected_expenditure_cents = 7,
                    quarter_one_total_cents = 7, active = FALSE, model_version = 'LEGACY'
                WHERE id = ?
                """, E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_BUDGET_ALPHA.toString());
        jdbc.update("""
                UPDATE contract_execution_line
                SET payment_amount_cents = 90000, tax_included_amount_cents = 90000,
                    tax_excluded_amount_cents = 90000, payable_amount_cents = 90000,
                    accrual_amount_cents = 90000
                WHERE id = ?
                """, E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_EXECUTION_LINE.toString());
        jdbc.update("""
                UPDATE budget_contract_detail
                SET payment_status_code = 'ACCRUED', payment_date = NULL,
                    payment_amount_cents = 90000, execution_remarks = 'damaged', active = FALSE
                WHERE id = ?
                """, E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_TARGET_ALPHA.toString());
    }

    private static void assertRepairedFixtureFacts(JdbcTemplate jdbc) {
        Map<String, Object> project = jdbc.queryForMap("""
                SELECT project_name, annual_expected_expenditure_cents,
                       quarter_one_total_cents, active, model_version
                FROM budget_project WHERE id = ?
                """, E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_BUDGET_ALPHA.toString());
        assertEquals("验收支付分摊项目甲", project.get("project_name"));
        assertEquals(100000L, ((Number) project.get("annual_expected_expenditure_cents")).longValue());
        assertEquals(100000L, ((Number) project.get("quarter_one_total_cents")).longValue());
        assertEquals(true, project.get("active"));
        assertEquals("DETAIL", project.get("model_version"));

        Map<String, Object> source = jdbc.queryForMap("""
                SELECT payment_amount_cents, tax_included_amount_cents,
                       tax_excluded_amount_cents, payable_amount_cents, accrual_amount_cents
                FROM contract_execution_line WHERE id = ?
                """, E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_EXECUTION_LINE.toString());
        assertEquals(100000L, ((Number) source.get("payment_amount_cents")).longValue());
        assertEquals(100000L, ((Number) source.get("tax_included_amount_cents")).longValue());
        assertEquals(100000L, ((Number) source.get("tax_excluded_amount_cents")).longValue());
        assertEquals(100000L, ((Number) source.get("payable_amount_cents")).longValue());
        assertEquals(100000L, ((Number) source.get("accrual_amount_cents")).longValue());

        Map<String, Object> target = jdbc.queryForMap("""
                SELECT payment_status_code, payment_date, payment_amount_cents,
                       execution_remarks, active
                FROM budget_contract_detail WHERE id = ?
                """, E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_TARGET_ALPHA.toString());
        assertEquals("PAID", target.get("payment_status_code"));
        assertEquals(java.sql.Date.valueOf("2026-06-15"), target.get("payment_date"));
        assertEquals(100000L, ((Number) target.get("payment_amount_cents")).longValue());
        assertEquals("甲目标", target.get("execution_remarks"));
        assertEquals(true, target.get("active"));
    }

    private static Map<String, Long> fixtureVersions(JdbcTemplate jdbc) {
        return Map.of(
                "project", version(jdbc, "budget_project",
                        E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_BUDGET_ALPHA.toString()),
                "source", version(jdbc, "contract_execution_line",
                        E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_EXECUTION_LINE.toString()),
                "target", version(jdbc, "budget_contract_detail",
                        E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_TARGET_ALPHA.toString()));
    }

    private static long version(JdbcTemplate jdbc, String table, String id) {
        return jdbc.queryForObject("SELECT version FROM " + table + " WHERE id = ?", Long.class, id);
    }
}
