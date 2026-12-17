package com.smartbusiness.platform.reporting.infrastructure;

import java.time.LocalDate;
import java.util.List;

import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import com.smartbusiness.platform.reporting.application.ValidatedMetricQuery;
import com.smartbusiness.platform.reporting.domain.MetricDefinition;
import com.smartbusiness.platform.reporting.domain.MetricDimension;
import com.smartbusiness.platform.reporting.domain.MetricRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetricSqlCompilerTest {

    private final MetricRegistry registry = new MetricRegistry();
    private final MetricSqlCompiler compiler = new MetricSqlCompiler();

    @Test
    void appliesTheRequestedLimitToEveryVariableCardinalityGroupedAggregate() {
        MetricSqlCompiler.CompiledSql monthly = aggregate("CONTRACT_PAID", MetricDimension.MONTH, 1);
        MetricSqlCompiler.CompiledSql categories = aggregate("BUDGET_ANNUAL_EXPECTED", MetricDimension.PRIMARY_CATEGORY, 1);

        assertTrue(monthly.sql().endsWith("ORDER BY group_label LIMIT :limit"));
        assertTrue(categories.sql().endsWith("ORDER BY group_label LIMIT :limit"));
        assertEquals(1, monthly.parameters().getValue("limit"));
        assertEquals(1, categories.parameters().getValue("limit"));
    }

    @Test
    void actualPaymentYearComesFromThePaymentDateInsteadOfTheContractYear() {
        MetricSqlCompiler.CompiledSql aggregate = aggregate("CONTRACT_PAID", MetricDimension.MONTH, 12);
        MetricDefinition definition = registry.require("CONTRACT_PAID");
        MetricSqlCompiler.CompiledSql state = compiler.state(
                new ValidatedMetricQuery(definition, 2026, MetricDimension.MONTH, List.of(), 12),
                DataScopeContext.all(), LocalDate.of(2026, 12, 9));

        assertTrue(aggregate.sql().contains("l.actual_payment_date >= :yearStart"));
        assertTrue(aggregate.sql().contains("l.actual_payment_date < :yearEnd"));
        assertFalse(aggregate.sql().contains("c.fiscal_year = :year"));
        assertEquals(LocalDate.of(2026, 1, 1), aggregate.parameters().getValue("yearStart"));
        assertEquals(LocalDate.of(2027, 1, 1), aggregate.parameters().getValue("yearEnd"));
        assertTrue(state.sql().contains("line.actual_payment_date >= :yearStart"));
        assertTrue(state.sql().contains("line.actual_payment_date < :yearEnd"));
        assertFalse(state.sql().contains("c.fiscal_year = :year"));
    }

    @Test
    void emitsAnUngroupedAggregateForNoneWithoutResolvingAGroupExpression() {
        MetricSqlCompiler.CompiledSql aggregate = aggregate("CONTRACT_TOTAL", MetricDimension.NONE, 1);

        assertTrue(aggregate.sql().contains("CAST(NULL AS CHAR) AS group_label"));
        assertFalse(aggregate.sql().contains("GROUP BY"));
        assertFalse(aggregate.sql().contains("ORDER BY group_label LIMIT :limit"));
    }

    @Test
    void annualExpectedUsesDetailRowsForDetailProjectsAndThePreservedRootForLegacyProjects() {
        MetricSqlCompiler.CompiledSql aggregate = aggregate(
                "BUDGET_ANNUAL_EXPECTED", MetricDimension.NONE, 1);

        assertTrue(aggregate.sql().contains("p.model_version = 'DETAIL'"));
        assertTrue(aggregate.sql().contains("budget_contract_detail"));
        assertTrue(aggregate.sql().contains("payment_amount_cents"));
        assertTrue(aggregate.sql().contains("p.annual_expected_expenditure_cents"));
    }

    @Test
    void payableAndAccrualUseClauseFactsInsteadOfLegacyContractRootAmounts() {
        MetricSqlCompiler.CompiledSql payable = aggregate("CONTRACT_PAYABLE", MetricDimension.NONE, 1);
        MetricSqlCompiler.CompiledSql accrual = aggregate("CONTRACT_ACCRUAL", MetricDimension.NONE, 1);

        assertTrue(payable.sql().contains("contract_execution_line"));
        assertTrue(payable.sql().contains("payable_amount_cents"));
        assertFalse(payable.sql().contains("c.payable_amount_cents"));
        assertTrue(accrual.sql().contains("contract_execution_line"));
        assertTrue(accrual.sql().contains("accrual_amount_cents"));
        assertFalse(accrual.sql().contains("c.current_year_accrual_cents"));
    }

    @Test
    void exposureUsesClausePayableAndAuthoritativePaidFactsWithoutLegacyRootFallback() {
        MetricSqlCompiler.CompiledSql exposure = aggregate("CONTRACT_EXPOSURE", MetricDimension.NONE, 1);

        assertTrue(exposure.sql().contains("payable_amount_cents"));
        assertTrue(exposure.sql().contains("payment_amount_cents"));
        assertFalse(exposure.sql().contains("c.payable_amount_cents"));
    }

    @Test
    void projectPaidUnionsDetailAndLegacyMonthlyTargetsExactlyOnce() {
        MetricSqlCompiler.CompiledSql aggregate = aggregate("BUDGET_PROJECT_PAID", MetricDimension.NONE, 1);

        assertTrue(aggregate.sql().contains("target_model = 'CONTRACT_DETAIL'"));
        assertTrue(aggregate.sql().contains("budget_contract_detail"));
        assertTrue(aggregate.sql().contains("target_model = 'LEGACY_MONTHLY'"));
        assertTrue(aggregate.sql().contains("budget_monthly_detail"));
        assertTrue(aggregate.sql().contains("UNION ALL"));
    }

    @Test
    void truncatesQuarterlyAggregateInQ1ThroughQ4OrderAtTheRequestedLimit() {
        MetricSqlCompiler.CompiledSql quarters = aggregate("BUDGET_QUARTER_PLANNED", MetricDimension.QUARTER, 2);

        assertTrue(quarters.sql().contains("SELECT 1 AS sort_order, 'Q1' AS group_label"));
        assertTrue(quarters.sql().contains("SELECT 4 AS sort_order, 'Q4' AS group_label"));
        assertTrue(quarters.sql().endsWith("ORDER BY sort_order LIMIT :limit"));
        assertEquals(2, quarters.parameters().getValue("limit"));
    }

    @Test
    void pagesQuarterlyDetailsByWholeProjectsBeforeExpandingTheirFourQuarters() {
        MetricSqlCompiler.CompiledSql details = details("BUDGET_QUARTER_PLANNED", MetricDimension.QUARTER, 50);

        assertTrue(details.sql().contains("'Q1' AS period, p.quarter_one_total_cents AS amount_cents"));
        assertTrue(details.sql().contains("'Q4' AS period, p.quarter_four_total_cents AS amount_cents"));
        assertTrue(details.sql().contains("UNION ALL"));
        assertTrue(details.sql().contains("SELECT p.id, p.project_name FROM budget_project p"));
        assertTrue(details.sql().contains("ORDER BY p.project_name, p.id LIMIT :projectLimit"));
        assertTrue(details.sql().endsWith("ORDER BY subject_label, id, period_order"));
        assertEquals(13, details.parameters().getValue("projectLimit"));
    }

    private MetricSqlCompiler.CompiledSql aggregate(String metricId, MetricDimension dimension, int limit) {
        MetricDefinition definition = registry.require(metricId);
        return compiler.aggregate(new ValidatedMetricQuery(definition, 2026, dimension, List.of(), limit),
                DataScopeContext.all(), LocalDate.of(2026, 12, 9));
    }

    private MetricSqlCompiler.CompiledSql details(String metricId, MetricDimension dimension, int limit) {
        MetricDefinition definition = registry.require(metricId);
        return compiler.details(new ValidatedMetricQuery(definition, 2026, dimension, List.of(), limit),
                DataScopeContext.all(), LocalDate.of(2026, 12, 9));
    }
}
