package com.smartbusiness.platform.contract;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Run with an empty MySQL schema reachable from the test runner's Docker network. */
@EnabledIfEnvironmentVariable(named = "CONTRACT_MIGRATION_TEST_JDBC_URL", matches = ".+")
class ContractSpreadsheetMigrationIT {

    private static final String FIRST = "00000000-0000-0000-0000-000000000002";
    private static final String LEGACY = "00000000-0000-0000-0000-000000000003";
    private static final String LAST = "00000000-0000-0000-0000-000000000001";

    @Test
    void v12ReconcilesLegacyContractsAndAllocatesNewSerials() throws Exception {
        var dataSource = new DriverManagerDataSource(
                System.getenv("CONTRACT_MIGRATION_TEST_JDBC_URL"),
                System.getenv("CONTRACT_MIGRATION_TEST_USERNAME"),
                System.getenv("CONTRACT_MIGRATION_TEST_PASSWORD"));
        var jdbc = new JdbcTemplate(dataSource);
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()
                """, Integer.class));

        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("11")).load().migrate();
        insertContract(jdbc, LAST, "2026-01-02 00:00:00", null);
        insertContract(jdbc, LEGACY, "2026-01-01 00:00:00", 25_000_000L);
        insertContract(jdbc, FIRST, "2026-01-01 00:00:00", null);
        jdbc.update("""
                UPDATE contract
                SET total_amount_cents = 30000000, last_year_accrual_cents = 1100000,
                    current_year_accrual_cents = 2200000, current_year_budget_cents = 3300000,
                    write_off_amount_cents = 4400000, accrual_status_code = 'ACCRUED', version = 7
                WHERE id = ?
                """, LEGACY);
        jdbc.update("""
                INSERT INTO contract_execution_line (
                    id, contract_id, sort_order, payment_status, expected_payment_date, actual_payment_date,
                    payment_amount_cents, tax_included_amount_cents, tax_excluded_amount_cents, input_tax_amount_cents,
                    created_at, created_by, updated_at, updated_by
                ) VALUES
                    ('10000000-0000-0000-0000-000000000001', ?, 1, 'PAID', '2026-02-01', '2026-02-02',
                     3000000, 3000000, 2800000, 200000, CURRENT_TIMESTAMP(6), 'TEST', CURRENT_TIMESTAMP(6), 'TEST'),
                    ('10000000-0000-0000-0000-000000000002', ?, 2, 'UNPAID', '2026-03-01', NULL,
                     NULL, NULL, NULL, NULL, CURRENT_TIMESTAMP(6), 'TEST', CURRENT_TIMESTAMP(6), 'TEST'),
                    ('10000000-0000-0000-0000-000000000003', ?, 3, 'UNPAID', NULL, NULL,
                     NULL, NULL, NULL, NULL, CURRENT_TIMESTAMP(6), 'TEST', CURRENT_TIMESTAMP(6), 'TEST')
                """, LEGACY, LEGACY, LEGACY);
        String legacyFinancialsSql = """
                SELECT total_amount_cents, payable_amount_cents, last_year_accrual_cents,
                       current_year_accrual_cents, current_year_budget_cents, write_off_amount_cents,
                       accrual_status_code, version
                FROM contract WHERE id = ?
                """;
        String legacyLinesSql = """
                SELECT id, version, sort_order, active, payment_status, expected_payment_date, actual_payment_date,
                       payment_amount_cents, tax_included_amount_cents, tax_excluded_amount_cents, input_tax_amount_cents
                FROM contract_execution_line WHERE contract_id = ? ORDER BY id
                """;
        var legacyFinancials = jdbc.queryForMap(legacyFinancialsSql, LEGACY);
        var legacyLines = jdbc.queryForList(legacyLinesSql, LEGACY);

        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();

        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM flyway_schema_history WHERE version = '12' AND success = TRUE
                """, Integer.class));
        assertEquals(legacyFinancials, jdbc.queryForMap(legacyFinancialsSql, LEGACY));
        assertEquals(25_000_000L, jdbc.queryForObject("""
                SELECT payable_amount_cents FROM contract WHERE id = ?
                """, Long.class, LEGACY));
        assertEquals(legacyLines, jdbc.queryForList(legacyLinesSql, LEGACY));
        assertEquals(3, jdbc.queryForObject("""
                SELECT COUNT(*) FROM contract_execution_line
                WHERE contract_id = ? AND payment_clause_text IS NULL AND payable_amount_cents IS NULL
                    AND accrual_status_code IS NULL AND accrual_date IS NULL AND accrual_amount_cents IS NULL
                    AND clause_payment_status IS NULL AND clause_payment_date IS NULL
                """, Integer.class, LEGACY));
        assertEquals(List.of(FIRST, LEGACY, LAST), jdbc.queryForList("""
                SELECT id FROM contract WHERE group_serial IN (1, 2, 3) ORDER BY group_serial
                """, String.class));

        var invalidStatus = assertThrows(UncategorizedSQLException.class, () -> jdbc.update("""
                UPDATE contract_execution_line SET clause_payment_status = 'UNPAID' WHERE contract_id = ?
                """, LEGACY));
        assertEquals(3819, invalidStatus.getSQLException().getErrorCode());
        assertEquals(3, jdbc.update("""
                UPDATE contract_execution_line SET clause_payment_status = CASE sort_order
                    WHEN 1 THEN 'PAID' WHEN 2 THEN 'ACCRUED' WHEN 3 THEN 'NOT_REQUIRED' END
                WHERE contract_id = ?
                """, LEGACY));

        String firstNew = "20000000-0000-0000-0000-000000000001";
        String secondNew = "20000000-0000-0000-0000-000000000002";
        var ready = new CountDownLatch(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var firstInsert = workers.submit(() -> insertConcurrentContract(jdbc, ready, firstNew));
            var secondInsert = workers.submit(() -> insertConcurrentContract(jdbc, ready, secondNew));
            firstInsert.get(10, TimeUnit.SECONDS);
            secondInsert.get(10, TimeUnit.SECONDS);
        }
        List<Long> allocatedSerials = jdbc.queryForList("""
                SELECT DISTINCT group_serial FROM contract WHERE id IN (?, ?) ORDER BY group_serial
                """, Long.class, firstNew, secondNew);
        assertEquals(2, allocatedSerials.size());
        assertTrue(allocatedSerials.getFirst() > 3);
    }

    private static Void insertConcurrentContract(JdbcTemplate jdbc, CountDownLatch ready, String id)
            throws InterruptedException {
        ready.countDown();
        assertTrue(ready.await(10, TimeUnit.SECONDS));
        insertContract(jdbc, id, "2026-01-03 00:00:00", null);
        return null;
    }

    private static void insertContract(JdbcTemplate jdbc, String id, String createdAt, Long payableAmountCents) {
        jdbc.update("""
                INSERT INTO contract (id, fiscal_year, contract_number_raw, contract_number_normalized,
                    name, payable_amount_cents, created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, ?, 'Migration fixture', ?, ?, 'TEST', ?, 'TEST')
                """, id, id, id, payableAmountCents, createdAt, createdAt);
    }
}
