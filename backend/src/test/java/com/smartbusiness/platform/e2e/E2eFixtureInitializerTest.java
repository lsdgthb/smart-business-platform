package com.smartbusiness.platform.e2e;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class E2eFixtureInitializerTest {

    @Test
    void paymentAllocationFixturesUseDedicatedDeterministicRowsAndResetOnlyTheirActiveAllocations() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        E2eFixtureInitializer.E2eFixtureSeeder seeder =
                new E2eFixtureInitializer.E2eFixtureSeeder(jdbcTemplate, null, null, null);

        seeder.seedPaymentAllocationFixtures();
        seeder.seedPaymentAllocationFixtures();

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate, times(12)).update(sql.capture(), parameters.capture());

        List<String> statements = sql.getAllValues();
        List<Object[]> arguments = parameters.getAllValues();
        assertEquals(12, statements.size());

        List<Integer> sources = statementIndexes(statements, "INSERT INTO contract_execution_line");
        assertEquals(2, sources.size());
        int source = sources.getFirst();
        assertTrue(statements.get(source).contains("'PAID'"));
        assertTrue(statements.get(source).contains("100000"));
        assertEquals(E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_EXECUTION_LINE.toString(), arguments.get(source)[0]);

        List<Integer> projects = statementIndexes(statements, "INSERT INTO budget_project");
        assertEquals(4, projects.size());
        assertEquals(E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_BUDGET_ALPHA.toString(), arguments.get(projects.get(0))[0]);
        assertEquals("a2a00000-0000-4000-8000-000000000001", arguments.get(projects.get(0))[3]);
        assertEquals(E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_BUDGET_BETA.toString(), arguments.get(projects.get(1))[0]);
        assertEquals("b2b00000-0000-4000-8000-000000000002", arguments.get(projects.get(1))[3]);

        List<Integer> targets = statementIndexes(statements, "INSERT INTO budget_contract_detail");
        assertEquals(4, targets.size());
        assertEquals(E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_TARGET_ALPHA.toString(), arguments.get(targets.get(0))[0]);
        assertEquals(E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_TARGET_BETA.toString(), arguments.get(targets.get(1))[0]);
        assertTrue(statements.get(targets.get(0)).contains("'PAID'"));

        List<Integer> resets = statementIndexes(statements, "UPDATE contract_payment_allocation");
        assertEquals(2, resets.size());
        for (int reset : resets) {
            String normalized = statements.get(reset).replaceAll("\\s+", " ").trim();
            assertTrue(normalized.contains("SET active = FALSE, version = version + 1"));
            assertTrue(normalized.contains("WHERE active = TRUE AND (execution_line_id = ? OR budget_contract_detail_id IN (?, ?))"));
            assertArrayEquals(new Object[] {
                    "e2e-fixture",
                    E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_EXECUTION_LINE.toString(),
                    E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_TARGET_ALPHA.toString(),
                    E2eFixtureInitializer.E2eFixtureSeeder.ALLOCATION_TARGET_BETA.toString()
            }, arguments.get(reset));
        }
    }

    @Test
    void allocationBrowserUsersHaveTheRequiredCombinedReadPermissions() {
        Set<String> budget = E2eFixtureInitializer.E2eFixtureSeeder.permissionsFor("budget");
        Set<String> concurrency = E2eFixtureInitializer.E2eFixtureSeeder.permissionsFor("concurrency");
        Set<String> restricted = E2eFixtureInitializer.E2eFixtureSeeder.permissionsFor("restricted");

        assertEquals(Set.of("BUDGET_VIEW", "BUDGET_EDIT", "CONTRACT_VIEW", "INCIDENT_VIEW", "INCIDENT_EDIT", "OVERVIEW_VIEW"), budget);
        assertEquals(Set.of("BUDGET_VIEW", "BUDGET_EDIT", "CONTRACT_VIEW", "OVERVIEW_VIEW"), concurrency);
        assertEquals(Set.of("BUDGET_VIEW", "CONTRACT_VIEW", "INCIDENT_VIEW", "OVERVIEW_VIEW"), restricted);
        assertFalse(restricted.contains("BUDGET_EDIT"));
    }

    private static List<Integer> statementIndexes(List<String> statements, String fragment) {
        return java.util.stream.IntStream.range(0, statements.size())
                .filter(index -> statements.get(index).contains(fragment))
                .boxed()
                .toList();
    }
}
