package com.smartbusiness.platform.budget;

import java.util.List;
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

class BudgetContractDetailMigrationIT {

    private static final String CONTRACT_ID = "10000000-0000-0000-0000-000000000013";
    private static final String EXECUTION_LINE_ID = "20000000-0000-0000-0000-000000000013";
    private static final String PROJECT_ID = "30000000-0000-0000-0000-000000000013";
    private static final String MONTHLY_DETAIL_ID = "40000000-0000-0000-0000-000000000013";
    private static final String ALLOCATION_ID = "50000000-0000-0000-0000-000000000013";

    @Test
    void v13AddsDetailModelWithoutRewritingLegacyBudgetFacts() {
        String externalJdbcUrl = System.getenv("BUDGET_MIGRATION_TEST_JDBC_URL");
        if (externalJdbcUrl != null && !externalJdbcUrl.isBlank()) {
            verifyMigration(new DriverManagerDataSource(
                    externalJdbcUrl,
                    System.getenv("BUDGET_MIGRATION_TEST_USERNAME"),
                    System.getenv("BUDGET_MIGRATION_TEST_PASSWORD")));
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
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()
                """, Integer.class));

        migrateToV12(dataSource);
        insertLegacyFixture(jdbc);

        Map<String, Object> projectBefore = jdbc.queryForMap("""
                SELECT annual_expected_expenditure_cents, quarter_one_total_cents,
                       quarter_two_total_cents, quarter_three_total_cents, quarter_four_total_cents,
                       total_cents, write_off_amount_cents, active, version
                FROM budget_project WHERE id = ?
                """, PROJECT_ID);
        Map<String, Object> monthlyBefore = jdbc.queryForMap("""
                SELECT fiscal_year, budget_project_id, month_code, contract_id,
                       planned_amount_cents, active, version
                FROM budget_monthly_detail WHERE id = ?
                """, MONTHLY_DETAIL_ID);
        Map<String, Object> allocationBefore = jdbc.queryForMap("""
                SELECT fiscal_year, budget_monthly_detail_id, execution_line_id,
                       allocation_amount_cents, active, version
                FROM contract_payment_allocation WHERE id = ?
                """, ALLOCATION_ID);

        migrateToLatest(dataSource);

        assertEquals("LEGACY", jdbc.queryForObject(
                "SELECT model_version FROM budget_project WHERE id = ?", String.class, PROJECT_ID));
        assertEquals(1_234_567L, jdbc.queryForObject("""
                SELECT legacy_annual_expected_expenditure_cents
                FROM budget_project WHERE id = ?
                """, Long.class, PROJECT_ID));
        assertEquals(89_012L, jdbc.queryForObject("""
                SELECT legacy_project_write_off_cents
                FROM budget_project WHERE id = ?
                """, Long.class, PROJECT_ID));
        Map<String, Object> newBusinessLabels = jdbc.queryForMap("""
                SELECT business_group_name, owner_name FROM budget_project WHERE id = ?
                """, PROJECT_ID);
        assertNull(newBusinessLabels.get("business_group_name"));
        assertNull(newBusinessLabels.get("owner_name"));
        assertEquals(projectBefore, jdbc.queryForMap("""
                SELECT annual_expected_expenditure_cents, quarter_one_total_cents,
                       quarter_two_total_cents, quarter_three_total_cents, quarter_four_total_cents,
                       total_cents, write_off_amount_cents, active, version
                FROM budget_project WHERE id = ?
                """, PROJECT_ID));
        assertEquals(monthlyBefore, jdbc.queryForMap("""
                SELECT fiscal_year, budget_project_id, month_code, contract_id,
                       planned_amount_cents, active, version
                FROM budget_monthly_detail WHERE id = ?
                """, MONTHLY_DETAIL_ID));
        assertEquals(allocationBefore, jdbc.queryForMap("""
                SELECT fiscal_year, budget_monthly_detail_id, execution_line_id,
                       allocation_amount_cents, active, version
                FROM contract_payment_allocation WHERE id = ?
                """, ALLOCATION_ID));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM budget_contract_detail WHERE budget_project_id = ?
                """, Integer.class, PROJECT_ID));
        assertEquals(List.of(
                "信创替代建设", "基础设施运维", "（邮电、公杂）", "信息安全",
                "系统运维与工具", "IT治理", "数据能力建设"), jdbc.queryForList("""
                SELECT label_raw FROM dict_item
                WHERE type_code = 'BUDGET_IT_CATEGORY' AND active = TRUE
                ORDER BY sort_order, code
                """, String.class));
    }

    private static void migrateToV12(DataSource dataSource) {
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("12"))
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

    private static void insertLegacyFixture(JdbcTemplate jdbc) {
        jdbc.update("""
                INSERT INTO contract (
                    id, fiscal_year, contract_number_raw, contract_number_normalized, name,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, 'HT-MIGRATION-013', 'HT-MIGRATION-013', '迁移夹具合同',
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, CONTRACT_ID);
        jdbc.update("""
                INSERT INTO contract_execution_line (
                    id, contract_id, sort_order, payment_status, actual_payment_date,
                    payment_amount_cents, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, 1, 'PAID', '2026-01-20', 100000,
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, EXECUTION_LINE_ID, CONTRACT_ID);
        jdbc.update("""
                INSERT INTO budget_project (
                    id, fiscal_year, project_name, primary_category_code,
                    annual_expected_expenditure_cents, quarter_one_total_cents,
                    quarter_two_total_cents, quarter_three_total_cents, quarter_four_total_cents,
                    total_cents, write_off_amount_cents, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, '历史预算', 'CAT_1_OPERATIONS', 1234567, 0, 0, 0, 0,
                    7654321, 89012, TRUE, 4,
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, PROJECT_ID);
        jdbc.update("""
                INSERT INTO budget_monthly_detail (
                    id, fiscal_year, budget_project_id, month_code, contract_id,
                    planned_amount_cents, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, 'MONTH_01', ?, 100000, TRUE, 2,
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, MONTHLY_DETAIL_ID, PROJECT_ID, CONTRACT_ID);
        jdbc.update("""
                INSERT INTO contract_payment_allocation (
                    id, fiscal_year, budget_monthly_detail_id, execution_line_id,
                    allocation_amount_cents, active, version,
                    created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, ?, 80000, TRUE, 3,
                    UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
                """, ALLOCATION_ID, MONTHLY_DETAIL_ID, EXECUTION_LINE_ID);
    }
}
