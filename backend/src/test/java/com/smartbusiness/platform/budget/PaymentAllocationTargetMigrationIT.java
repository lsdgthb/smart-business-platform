package com.smartbusiness.platform.budget;

import java.util.Map;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PaymentAllocationTargetMigrationIT {

    private static final String CONTRACT_ID = "10000000-0000-0000-0000-000000000014";
    private static final String EXECUTION_LINE_ID = "20000000-0000-0000-0000-000000000014";
    private static final String UNIQUE_PROJECT_ID = "30000000-0000-0000-0000-000000000141";
    private static final String MISSING_PROJECT_ID = "30000000-0000-0000-0000-000000000142";
    private static final String AMBIGUOUS_PROJECT_ID = "30000000-0000-0000-0000-000000000143";
    private static final String UNIQUE_MONTHLY_ID = "40000000-0000-0000-0000-000000000141";
    private static final String MISSING_MONTHLY_ID = "40000000-0000-0000-0000-000000000142";
    private static final String AMBIGUOUS_MONTHLY_ID = "40000000-0000-0000-0000-000000000143";
    private static final String UNIQUE_DETAIL_ID = "41000000-0000-0000-0000-000000000141";
    private static final String AMBIGUOUS_DETAIL_A_ID = "41000000-0000-0000-0000-000000000142";
    private static final String AMBIGUOUS_DETAIL_B_ID = "41000000-0000-0000-0000-000000000143";
    private static final String UNIQUE_ALLOCATION_ID = "50000000-0000-0000-0000-000000000141";
    private static final String MISSING_ALLOCATION_ID = "50000000-0000-0000-0000-000000000142";
    private static final String AMBIGUOUS_ALLOCATION_ID = "50000000-0000-0000-0000-000000000143";

    @Test
    void v14MigratesOnlyUniquelyVerifiedTargetsWithoutChangingPaymentOrAllocationFacts() {
        String externalJdbcUrl = System.getenv("PAYMENT_ALLOCATION_MIGRATION_TEST_JDBC_URL");
        if (externalJdbcUrl != null && !externalJdbcUrl.isBlank()) {
            verifyMigration(new DriverManagerDataSource(
                    externalJdbcUrl,
                    System.getenv("PAYMENT_ALLOCATION_MIGRATION_TEST_USERNAME"),
                    System.getenv("PAYMENT_ALLOCATION_MIGRATION_TEST_PASSWORD")));
            return;
        }
        try (var mysql = new MySQLContainer<>("mysql:8.4")
                .withUsername("platform_test")
                .withPassword("platform_test_password")) {
            mysql.start();
            verifyMigration(new DriverManagerDataSource(
                    mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword()));
        }
    }

    private static void verifyMigration(DataSource dataSource) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()", Integer.class));

        migrateToV13(dataSource);
        insertFixture(jdbc);
        Map<String, Object> paymentBefore = paymentFacts(jdbc);
        Map<String, Object> uniqueBefore = allocationFacts(jdbc, UNIQUE_ALLOCATION_ID);
        Map<String, Object> missingBefore = allocationFacts(jdbc, MISSING_ALLOCATION_ID);
        Map<String, Object> ambiguousBefore = allocationFacts(jdbc, AMBIGUOUS_ALLOCATION_ID);

        migrateToLatest(dataSource);

        assertEquals(paymentBefore, paymentFacts(jdbc));
        assertEquals(uniqueBefore, allocationFacts(jdbc, UNIQUE_ALLOCATION_ID));
        assertEquals(missingBefore, allocationFacts(jdbc, MISSING_ALLOCATION_ID));
        assertEquals(ambiguousBefore, allocationFacts(jdbc, AMBIGUOUS_ALLOCATION_ID));

        Map<String, Object> migrated = allocationTarget(jdbc, UNIQUE_ALLOCATION_ID);
        assertEquals("CONTRACT_DETAIL", migrated.get("target_model"));
        assertNull(migrated.get("budget_monthly_detail_id"));
        assertEquals(UNIQUE_DETAIL_ID, migrated.get("budget_contract_detail_id"));
        assertEquals(UNIQUE_MONTHLY_ID, migrated.get("legacy_monthly_detail_id"));

        assertLegacyTarget(allocationTarget(jdbc, MISSING_ALLOCATION_ID), MISSING_MONTHLY_ID);
        assertLegacyTarget(allocationTarget(jdbc, AMBIGUOUS_ALLOCATION_ID), AMBIGUOUS_MONTHLY_ID);

        assertEquals(80000L, jdbc.queryForObject("""
                SELECT COALESCE(SUM(allocation_amount_cents), 0)
                FROM contract_payment_allocation
                WHERE execution_line_id = ? AND active = TRUE
                """, Long.class, EXECUTION_LINE_ID));
    }

    private static void assertLegacyTarget(Map<String, Object> target, String monthlyId) {
        assertEquals("LEGACY_MONTHLY", target.get("target_model"));
        assertEquals(monthlyId, target.get("budget_monthly_detail_id"));
        assertNull(target.get("budget_contract_detail_id"));
        assertEquals(monthlyId, target.get("legacy_monthly_detail_id"));
    }

    private static Map<String, Object> paymentFacts(JdbcTemplate jdbc) {
        return jdbc.queryForMap("""
                SELECT id, contract_id, sort_order, payment_status, actual_payment_date,
                       payment_amount_cents, active, version, created_at, created_by, updated_at, updated_by
                FROM contract_execution_line WHERE id = ?
                """, EXECUTION_LINE_ID);
    }

    private static Map<String, Object> allocationFacts(JdbcTemplate jdbc, String id) {
        return jdbc.queryForMap("""
                SELECT id, fiscal_year, execution_line_id, allocation_amount_cents, active, version,
                       created_at, created_by, updated_at, updated_by
                FROM contract_payment_allocation WHERE id = ?
                """, id);
    }

    private static Map<String, Object> allocationTarget(JdbcTemplate jdbc, String id) {
        return jdbc.queryForMap("""
                SELECT target_model, budget_monthly_detail_id, budget_contract_detail_id, legacy_monthly_detail_id
                FROM contract_payment_allocation WHERE id = ?
                """, id);
    }

    private static void migrateToV13(DataSource dataSource) {
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("13"))
                .load()
                .migrate();
    }

    private static void migrateToLatest(DataSource dataSource) {
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    private static void insertFixture(JdbcTemplate jdbc) {
        jdbc.update("""
                INSERT INTO contract (
                    id, fiscal_year, contract_number_raw, contract_number_normalized, name,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, 'HT-ALLOCATION-MIGRATION-014', 'HT-ALLOCATION-MIGRATION-014', '分摊目标迁移合同',
                    '2026-01-01 00:00:00.000001', 'fixture', '2026-01-01 00:00:00.000002', 'fixture')
                """, CONTRACT_ID);
        jdbc.update("""
                INSERT INTO contract_execution_line (
                    id, contract_id, sort_order, payment_status, actual_payment_date,
                    payment_amount_cents, active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, 1, 'PAID', '2026-01-20', 100000, TRUE, 7,
                    '2026-01-01 00:00:00.000003', 'fixture', '2026-01-01 00:00:00.000004', 'fixture')
                """, EXECUTION_LINE_ID, CONTRACT_ID);

        insertProject(jdbc, UNIQUE_PROJECT_ID, "唯一匹配项目");
        insertProject(jdbc, MISSING_PROJECT_ID, "无匹配项目");
        insertProject(jdbc, AMBIGUOUS_PROJECT_ID, "歧义项目");
        insertMonthly(jdbc, UNIQUE_MONTHLY_ID, UNIQUE_PROJECT_ID);
        insertMonthly(jdbc, MISSING_MONTHLY_ID, MISSING_PROJECT_ID);
        insertMonthly(jdbc, AMBIGUOUS_MONTHLY_ID, AMBIGUOUS_PROJECT_ID);
        insertDetail(jdbc, UNIQUE_DETAIL_ID, UNIQUE_PROJECT_ID);
        insertDetail(jdbc, AMBIGUOUS_DETAIL_A_ID, AMBIGUOUS_PROJECT_ID);
        insertDetail(jdbc, AMBIGUOUS_DETAIL_B_ID, AMBIGUOUS_PROJECT_ID);
        insertAllocation(jdbc, UNIQUE_ALLOCATION_ID, UNIQUE_MONTHLY_ID, 30000L, 3L);
        insertAllocation(jdbc, MISSING_ALLOCATION_ID, MISSING_MONTHLY_ID, 20000L, 4L);
        insertAllocation(jdbc, AMBIGUOUS_ALLOCATION_ID, AMBIGUOUS_MONTHLY_ID, 30000L, 5L);
    }

    private static void insertProject(JdbcTemplate jdbc, String id, String name) {
        jdbc.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, model_version, project_name, primary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                    quarter_three_total_cents, quarter_four_total_cents, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, 'DETAIL', ?, 'CAT_1_OPERATIONS', 0, 0, 0, 0, 0, TRUE, 2,
                    '2026-01-01 00:00:00.000005', 'fixture', '2026-01-01 00:00:00.000006', 'fixture')
                """, id, name);
    }

    private static void insertMonthly(JdbcTemplate jdbc, String id, String projectId) {
        jdbc.update("""
                INSERT INTO budget_monthly_detail (
                    id, fiscal_year, budget_project_id, month_code, contract_id,
                    planned_amount_cents, active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 'MONTH_01', ?, 100000, TRUE, 2,
                    '2026-01-01 00:00:00.000007', 'fixture', '2026-01-01 00:00:00.000008', 'fixture')
                """, id, projectId, CONTRACT_ID);
    }

    private static void insertDetail(JdbcTemplate jdbc, String id, String projectId) {
        jdbc.update("""
                INSERT INTO budget_contract_detail (
                    id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,
                    payment_status_code, payment_date, payment_amount_cents, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 2026, ?, 'PAID', '2026-01-20', 100000, TRUE, 1,
                    '2026-01-01 00:00:00.000009', 'fixture', '2026-01-01 00:00:00.000010', 'fixture')
                """, id, projectId, CONTRACT_ID);
    }

    private static void insertAllocation(JdbcTemplate jdbc, String id, String monthlyId, long cents, long version) {
        jdbc.update("""
                INSERT INTO contract_payment_allocation (
                    id, fiscal_year, budget_monthly_detail_id, execution_line_id,
                    allocation_amount_cents, active, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, ?, ?, TRUE, ?,
                    '2026-01-01 00:00:00.000011', 'fixture', '2026-01-01 00:00:00.000012', 'fixture')
                """, id, monthlyId, EXECUTION_LINE_ID, cents, version);
    }
}
