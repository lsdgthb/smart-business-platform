package com.smartbusiness.platform.reporting.infrastructure;

import java.time.LocalDate;
import java.util.List;

import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import com.smartbusiness.platform.reporting.application.ValidatedMetricQuery;
import com.smartbusiness.platform.reporting.domain.MetricDimension;
import com.smartbusiness.platform.reporting.domain.MetricFilterField;
import com.smartbusiness.platform.reporting.domain.MetricPlan;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Component;

/**
 * Compiles a validated enum-only metric request into one of the finite server-owned plans. Client
 * input is used exclusively as named JDBC values. It never becomes a column, operator, table,
 * function, SQL clause, or scope predicate.
 */
@Component
public final class MetricSqlCompiler {

    public CompiledSql aggregate(ValidatedMetricQuery query, DataScopeContext scope, LocalDate asOfDate) {
        MapSqlParameterSource parameters = baseParameters(query, asOfDate);
        if (query.definition().plan() == MetricPlan.BUDGET_QUARTER_PLANNED) {
            return new CompiledSql(quarterPlan(query, scope, parameters), parameters);
        }
        Source source = aggregateSource(query.definition().plan());
        StringBuilder where = where(query, scope, parameters, source.scopeAlias());
        String expression = amountExpression(query.definition().plan());
        if (query.dimension() == MetricDimension.NONE) {
            return new CompiledSql("SELECT COALESCE(SUM(" + expression + "), 0) AS amount_cents, "
                    + "CAST(NULL AS CHAR) AS group_label " + source.from() + where, parameters);
        }
        String groupExpression = groupExpression(query.dimension());
        return new CompiledSql("SELECT COALESCE(SUM(" + expression + "), 0) AS amount_cents, "
                + groupExpression + " AS group_label " + source.from() + where
                + " GROUP BY " + groupExpression + " ORDER BY group_label LIMIT :limit", parameters);
    }

    /** Computes the complete selected total independently of a grouped row limit. */
    public CompiledSql total(ValidatedMetricQuery query, DataScopeContext scope, LocalDate asOfDate) {
        MapSqlParameterSource parameters = baseParameters(query, asOfDate);
        Source source = aggregateSource(query.definition().plan());
        StringBuilder where = where(query, scope, parameters, source.scopeAlias());
        return new CompiledSql("SELECT COALESCE(SUM(" + amountExpression(query.definition().plan())
                + "), 0) AS amount_cents " + source.from() + where, parameters);
    }

    /** Counts roots and estimated facts separately so no-data states are never guessed from zero. */
    public CompiledSql state(ValidatedMetricQuery query, DataScopeContext scope, LocalDate asOfDate) {
        MapSqlParameterSource parameters = baseParameters(query, asOfDate);
        RootSource root = stateRootSource(query.definition().plan());
        StringBuilder scopedWhere = rootWhere(query, scope, parameters, root.alias());
        String sql = "SELECT (SELECT COUNT(*) FROM " + root.table() + ") AS database_record_count, "
                + "COUNT(*) AS scoped_record_count, COALESCE(SUM(CASE WHEN "
                + estimatedPredicate(query, query.definition().plan(), root.alias())
                + " THEN 1 ELSE 0 END), 0) AS estimated_record_count FROM "
                + root.table() + " " + root.alias() + scopedWhere;
        return new CompiledSql(sql, parameters);
    }

    public CompiledSql details(ValidatedMetricQuery query, DataScopeContext scope, LocalDate asOfDate) {
        int fetchLimit = query.definition().plan() == MetricPlan.BUDGET_QUARTER_PLANNED
                ? query.limit() / 4 + 1
                : query.limit() + 1;
        return details(query, scope, asOfDate, null, null, fetchLimit);
    }

    /** The service supplies only a decoded, signed project cursor; all values remain JDBC parameters. */
    public CompiledSql details(
            ValidatedMetricQuery query,
            DataScopeContext scope,
            LocalDate asOfDate,
            String cursorSubjectLabel,
            String cursorSubjectId,
            int projectLimit) {
        MapSqlParameterSource parameters = baseParameters(query, asOfDate);
        if (query.definition().plan() == MetricPlan.BUDGET_QUARTER_PLANNED) {
            parameters.addValue("projectLimit", projectLimit);
            return new CompiledSql(quarterDetailsPlan(query, scope, parameters, cursorSubjectLabel, cursorSubjectId), parameters);
        }
        Source source = aggregateSource(query.definition().plan());
        StringBuilder where = where(query, scope, parameters, source.scopeAlias());
        CursorExpressions cursorExpressions = cursorExpressions(query.definition().plan());
        if (cursorSubjectLabel != null && cursorSubjectId != null) {
            where.append(" AND (").append(cursorExpressions.subjectLabel()).append(" > :cursorSubjectLabel OR (")
                    .append(cursorExpressions.subjectLabel()).append(" = :cursorSubjectLabel AND ")
                    .append(cursorExpressions.rowId()).append(" > :cursorSubjectId))");
            parameters.addValue("cursorSubjectLabel", cursorSubjectLabel).addValue("cursorSubjectId", cursorSubjectId);
        }
        parameters.addValue("rowLimit", projectLimit);
        String amount = amountExpression(query.definition().plan());
        String projection = switch (query.definition().plan()) {
            case CONTRACT_PAID -> "l.id, c.id AS subject_id, c.name AS subject_label, "
                    + "DATE_FORMAT(l.actual_payment_date, '%Y-%m-%d') AS period, l.payment_amount_cents AS amount_cents, "
                    + "(l.payment_amount_cents IS NOT NULL) AS is_estimated ";
            case BUDGET_PROJECT_PAID -> "a.id, p.id AS subject_id, p.project_name AS subject_label, "
                    + "a.period AS period, a.allocation_amount_cents AS amount_cents, TRUE AS is_estimated ";
            case BUDGET_ANNUAL_EXPECTED -> "p.id, p.id AS subject_id, p.project_name AS subject_label, "
                    + "CAST(NULL AS CHAR) AS period, " + amount + " AS amount_cents, "
                    + estimatedPredicate(query, query.definition().plan(), "p") + " AS is_estimated ";
            case BUDGET_QUARTER_PLANNED -> "p.id, p.id AS subject_id, p.project_name AS subject_label, "
                    + "CAST(NULL AS CHAR) AS period, "
                    + "(p.quarter_one_total_cents + p.quarter_two_total_cents + p.quarter_three_total_cents + p.quarter_four_total_cents) AS amount_cents, "
                    + "TRUE AS is_estimated ";
            case CONTRACT_PAYABLE, CONTRACT_ACCRUAL -> "l.id, c.id AS subject_id, c.name AS subject_label, "
                    + "CAST(NULL AS CHAR) AS period, " + amount + " AS amount_cents, (" + amount
                    + " IS NOT NULL) AS is_estimated ";
            case CONTRACT_TOTAL, CONTRACT_EXPOSURE -> "c.id, c.id AS subject_id, c.name AS subject_label, "
                    + "CAST(NULL AS CHAR) AS period, " + amount + " AS amount_cents, "
                    + estimatedPredicate(query, query.definition().plan(), "c") + " AS is_estimated ";
            case INCIDENT_ESTIMATED_IMPACT -> "b.id, b.id AS subject_id, b.title AS subject_label, "
                    + "DATE_FORMAT(b.occurred_on, '%Y-%m-%d') AS period, b.estimated_impact_cents AS amount_cents, "
                    + "(b.estimated_impact_cents IS NOT NULL) AS is_estimated ";
        };
        return new CompiledSql("SELECT " + projection + source.from() + where
                + " ORDER BY subject_label, id LIMIT :rowLimit", parameters);
    }

    private MapSqlParameterSource baseParameters(ValidatedMetricQuery query, LocalDate asOfDate) {
        return new MapSqlParameterSource().addValue("year", query.year()).addValue("asOfDate", asOfDate)
                .addValue("yearStart", LocalDate.of(query.year(), 1, 1))
                .addValue("yearEnd", LocalDate.of(query.year() + 1, 1, 1))
                .addValue("limit", query.limit());
    }

    private String quarterPlan(ValidatedMetricQuery query, DataScopeContext scope, MapSqlParameterSource parameters) {
        return "SELECT group_label, amount_cents FROM (SELECT 1 AS sort_order, 'Q1' AS group_label, "
                + "COALESCE(SUM(p.quarter_one_total_cents), 0) AS amount_cents FROM budget_project p"
                + where(query, scope, parameters, "p")
                + " UNION ALL SELECT 2 AS sort_order, 'Q2' AS group_label, COALESCE(SUM(p.quarter_two_total_cents), 0) AS amount_cents FROM budget_project p"
                + where(query, scope, parameters, "p")
                + " UNION ALL SELECT 3 AS sort_order, 'Q3' AS group_label, COALESCE(SUM(p.quarter_three_total_cents), 0) AS amount_cents FROM budget_project p"
                + where(query, scope, parameters, "p")
                + " UNION ALL SELECT 4 AS sort_order, 'Q4' AS group_label, COALESCE(SUM(p.quarter_four_total_cents), 0) AS amount_cents FROM budget_project p"
                + where(query, scope, parameters, "p")
                + ") quarterly_plan ORDER BY sort_order LIMIT :limit";
    }

    private String quarterDetailsPlan(
            ValidatedMetricQuery query,
            DataScopeContext scope,
            MapSqlParameterSource parameters,
            String cursorSubjectLabel,
            String cursorSubjectId) {
        StringBuilder where = where(query, scope, parameters, "p");
        if (cursorSubjectLabel != null && cursorSubjectId != null) {
            where.append(" AND (p.project_name > :cursorSubjectLabel OR ")
                    .append("(p.project_name = :cursorSubjectLabel AND p.id > :cursorSubjectId))");
            parameters.addValue("cursorSubjectLabel", cursorSubjectLabel).addValue("cursorSubjectId", cursorSubjectId);
        }
        String selectedProjects = "WITH selected_projects AS (SELECT p.id, p.project_name FROM budget_project p"
                + where + " ORDER BY p.project_name, p.id LIMIT :projectLimit) ";
        String selected = " FROM selected_projects selected JOIN budget_project p ON p.id = selected.id";
        return selectedProjects + "SELECT id, subject_id, subject_label, period, amount_cents, is_estimated FROM ("
                + "SELECT p.id AS id, p.id AS subject_id, p.project_name AS subject_label, 1 AS period_order, "
                + "'Q1' AS period, p.quarter_one_total_cents AS amount_cents, (p.quarter_one_total_cents IS NOT NULL) AS is_estimated" + selected
                + " UNION ALL SELECT p.id AS id, p.id AS subject_id, p.project_name AS subject_label, 2 AS period_order, "
                + "'Q2' AS period, p.quarter_two_total_cents AS amount_cents, (p.quarter_two_total_cents IS NOT NULL) AS is_estimated" + selected
                + " UNION ALL SELECT p.id AS id, p.id AS subject_id, p.project_name AS subject_label, 3 AS period_order, "
                + "'Q3' AS period, p.quarter_three_total_cents AS amount_cents, (p.quarter_three_total_cents IS NOT NULL) AS is_estimated" + selected
                + " UNION ALL SELECT p.id AS id, p.id AS subject_id, p.project_name AS subject_label, 4 AS period_order, "
                + "'Q4' AS period, p.quarter_four_total_cents AS amount_cents, (p.quarter_four_total_cents IS NOT NULL) AS is_estimated" + selected
                + ") quarterly_details ORDER BY subject_label, id, period_order";
    }

    private Source aggregateSource(MetricPlan plan) {
        return switch (plan) {
            case BUDGET_ANNUAL_EXPECTED, BUDGET_QUARTER_PLANNED -> new Source(" FROM budget_project p", "p");
            case CONTRACT_TOTAL, CONTRACT_EXPOSURE -> new Source(" FROM contract c", "c");
            case CONTRACT_PAYABLE, CONTRACT_ACCRUAL -> new Source(
                    " FROM contract_execution_line l JOIN contract c ON c.id = l.contract_id", "c");
            case CONTRACT_PAID -> new Source(" FROM contract_execution_line l JOIN contract c ON c.id = l.contract_id", "c");
            case BUDGET_PROJECT_PAID -> new Source(" FROM ("
                    + "SELECT allocation.id, allocation.fiscal_year, allocation.allocation_amount_cents, "
                    + "detail.budget_project_id, CAST(NULL AS CHAR) AS period "
                    + "FROM contract_payment_allocation allocation "
                    + "JOIN budget_contract_detail detail ON detail.budget_fiscal_year = allocation.fiscal_year "
                    + "AND detail.id = allocation.budget_contract_detail_id "
                    + "WHERE allocation.active = TRUE AND allocation.target_model = 'CONTRACT_DETAIL' AND detail.active = TRUE "
                    + "UNION ALL "
                    + "SELECT allocation.id, allocation.fiscal_year, allocation.allocation_amount_cents, "
                    + "monthly.budget_project_id, monthly.month_code AS period "
                    + "FROM contract_payment_allocation allocation "
                    + "JOIN budget_monthly_detail monthly ON monthly.fiscal_year = allocation.fiscal_year "
                    + "AND monthly.id = allocation.budget_monthly_detail_id "
                    + "WHERE allocation.active = TRUE AND allocation.target_model = 'LEGACY_MONTHLY' AND monthly.active = TRUE"
                    + ") a JOIN budget_project p ON p.id = a.budget_project_id AND p.fiscal_year = a.fiscal_year", "p");
            case INCIDENT_ESTIMATED_IMPACT -> new Source(" FROM business_incident b", "b");
        };
    }

    private String amountExpression(MetricPlan plan) {
        return switch (plan) {
            case BUDGET_ANNUAL_EXPECTED -> "CASE WHEN p.model_version = 'DETAIL' THEN COALESCE(("
                    + "SELECT SUM(detail.payment_amount_cents) FROM budget_contract_detail detail "
                    + "WHERE detail.budget_fiscal_year = p.fiscal_year AND detail.budget_project_id = p.id "
                    + "AND detail.active = TRUE), 0) ELSE p.annual_expected_expenditure_cents END";
            case BUDGET_QUARTER_PLANNED -> "p.quarter_one_total_cents + p.quarter_two_total_cents + p.quarter_three_total_cents + p.quarter_four_total_cents";
            case CONTRACT_TOTAL -> "COALESCE(c.total_amount_cents, 0)";
            case CONTRACT_PAYABLE -> "l.payable_amount_cents";
            case CONTRACT_ACCRUAL -> "l.accrual_amount_cents";
            case CONTRACT_PAID -> "l.payment_amount_cents";
            case BUDGET_PROJECT_PAID -> "a.allocation_amount_cents";
            case CONTRACT_EXPOSURE -> "GREATEST(COALESCE((SELECT SUM(payable.payable_amount_cents) "
                    + "FROM contract_execution_line payable WHERE payable.contract_id = c.id AND payable.active = TRUE), 0) "
                    + "- COALESCE((SELECT SUM(paid.payment_amount_cents) FROM contract_execution_line paid "
                    + "WHERE paid.contract_id = c.id AND paid.active = TRUE AND paid.payment_status = 'PAID' "
                    + "AND paid.actual_payment_date <= :asOfDate), 0), 0)";
            case INCIDENT_ESTIMATED_IMPACT -> "COALESCE(b.estimated_impact_cents, 0)";
        };
    }

    private String groupExpression(MetricDimension dimension) {
        return switch (dimension) {
            case MONTH -> "DATE_FORMAT(l.actual_payment_date, '%Y-%m')";
            case PRIMARY_CATEGORY -> "p.primary_category_code";
            case NONE, QUARTER -> throw new IllegalArgumentException("dimension is not a grouped expression");
        };
    }

    private StringBuilder where(
            ValidatedMetricQuery query,
            DataScopeContext scope,
            MapSqlParameterSource parameters,
            String alias) {
        StringBuilder where = query.definition().plan() == MetricPlan.CONTRACT_PAID
                ? new StringBuilder(" WHERE l.actual_payment_date >= :yearStart AND l.actual_payment_date < :yearEnd AND ")
                        .append(alias).append(".active = TRUE")
                : new StringBuilder(" WHERE ").append(alias).append(".fiscal_year = :year AND ")
                        .append(alias).append(".active = TRUE");
        switch (query.definition().plan()) {
            case CONTRACT_PAID -> where.append(" AND l.active = TRUE AND l.payment_status = 'PAID' AND l.actual_payment_date <= :asOfDate");
            case CONTRACT_PAYABLE, CONTRACT_ACCRUAL -> where.append(" AND l.active = TRUE");
            default -> { }
        }
        appendScope(where, parameters, scope, alias);
        appendFilters(where, parameters, query, alias);
        return where;
    }

    private StringBuilder rootWhere(
            ValidatedMetricQuery query,
            DataScopeContext scope,
            MapSqlParameterSource parameters,
            String alias) {
        StringBuilder where = query.definition().plan() == MetricPlan.CONTRACT_PAID
                ? new StringBuilder(" WHERE ").append(alias).append(".active = TRUE AND EXISTS (")
                        .append("SELECT 1 FROM contract_execution_line line WHERE line.contract_id = ")
                        .append(alias).append(".id AND line.active = TRUE AND line.payment_status = 'PAID' ")
                        .append("AND line.actual_payment_date >= :yearStart AND line.actual_payment_date < :yearEnd)")
                : new StringBuilder(" WHERE ").append(alias).append(".fiscal_year = :year AND ")
                        .append(alias).append(".active = TRUE");
        appendScope(where, parameters, scope, alias);
        appendRootFilters(where, parameters, query, alias);
        return where;
    }

    private RootSource stateRootSource(MetricPlan plan) {
        return switch (plan) {
            case BUDGET_ANNUAL_EXPECTED, BUDGET_QUARTER_PLANNED, BUDGET_PROJECT_PAID ->
                    new RootSource("budget_project", "p");
            case CONTRACT_TOTAL, CONTRACT_PAYABLE, CONTRACT_ACCRUAL, CONTRACT_PAID, CONTRACT_EXPOSURE ->
                    new RootSource("contract", "c");
            case INCIDENT_ESTIMATED_IMPACT -> new RootSource("business_incident", "b");
        };
    }

    private String estimatedPredicate(ValidatedMetricQuery query, MetricPlan plan, String alias) {
        return switch (plan) {
            case BUDGET_ANNUAL_EXPECTED -> "((" + alias + ".model_version = 'DETAIL' AND EXISTS ("
                    + "SELECT 1 FROM budget_contract_detail detail WHERE detail.budget_fiscal_year = " + alias + ".fiscal_year "
                    + "AND detail.budget_project_id = " + alias + ".id AND detail.active = TRUE "
                    + "AND detail.payment_amount_cents IS NOT NULL)) OR (" + alias + ".model_version = 'LEGACY' "
                    + "AND " + alias + ".annual_expected_expenditure_cents IS NOT NULL))";
            case BUDGET_QUARTER_PLANNED -> "(" + alias + ".quarter_one_total_cents IS NOT NULL OR "
                    + alias + ".quarter_two_total_cents IS NOT NULL OR " + alias + ".quarter_three_total_cents IS NOT NULL OR "
                    + alias + ".quarter_four_total_cents IS NOT NULL)";
            case CONTRACT_TOTAL -> alias + ".total_amount_cents IS NOT NULL";
            case CONTRACT_PAYABLE, CONTRACT_EXPOSURE -> "EXISTS (SELECT 1 FROM contract_execution_line line "
                    + "WHERE line.contract_id = " + alias + ".id AND line.active = TRUE AND line.payable_amount_cents IS NOT NULL)";
            case CONTRACT_ACCRUAL -> "EXISTS (SELECT 1 FROM contract_execution_line line "
                    + "WHERE line.contract_id = " + alias + ".id AND line.active = TRUE AND line.accrual_amount_cents IS NOT NULL)";
            case CONTRACT_PAID -> "EXISTS (SELECT 1 FROM contract_execution_line line WHERE line.contract_id = "
                    + alias + ".id AND line.active = TRUE AND line.payment_status = 'PAID' "
                    + "AND line.actual_payment_date <= :asOfDate AND line.payment_amount_cents IS NOT NULL"
                    + paymentMonthCondition(query, "line") + ")";
            case BUDGET_PROJECT_PAID -> "EXISTS (SELECT 1 FROM contract_payment_allocation allocation "
                    + "LEFT JOIN budget_contract_detail detail ON allocation.target_model = 'CONTRACT_DETAIL' "
                    + "AND detail.budget_fiscal_year = allocation.fiscal_year AND detail.id = allocation.budget_contract_detail_id "
                    + "LEFT JOIN budget_monthly_detail monthly ON allocation.target_model = 'LEGACY_MONTHLY' "
                    + "AND monthly.fiscal_year = allocation.fiscal_year AND monthly.id = allocation.budget_monthly_detail_id "
                    + "WHERE allocation.active = TRUE AND allocation.fiscal_year = " + alias + ".fiscal_year AND (("
                    + "allocation.target_model = 'CONTRACT_DETAIL' AND detail.active = TRUE AND detail.budget_project_id = " + alias + ".id) OR ("
                    + "allocation.target_model = 'LEGACY_MONTHLY' AND monthly.active = TRUE AND monthly.budget_project_id = " + alias + ".id)))";
            case INCIDENT_ESTIMATED_IMPACT -> alias + ".estimated_impact_cents IS NOT NULL";
        };
    }

    private void appendScope(StringBuilder where, MapSqlParameterSource parameters, DataScopeContext scope, String alias) {
        if (scope.isAll()) return;
        if (scope.departmentIds().isEmpty() && scope.businessGroupIds().isEmpty() && scope.ownerIds().isEmpty()) {
            where.append(" AND 1 = 0");
            return;
        }
        where.append(" AND (");
        boolean hasPrevious = false;
        hasPrevious = appendScopePart(where, parameters, alias, "department_id", "scopeDepartmentIds", scope.departmentIds().stream().map(Object::toString).toList(), hasPrevious);
        hasPrevious = appendScopePart(where, parameters, alias, "business_group_id", "scopeBusinessGroupIds", scope.businessGroupIds().stream().map(Object::toString).toList(), hasPrevious);
        appendScopePart(where, parameters, alias, "owner_id", "scopeOwnerIds", scope.ownerIds().stream().map(Object::toString).toList(), hasPrevious);
        where.append(')');
    }

    private boolean appendScopePart(StringBuilder where, MapSqlParameterSource parameters, String alias, String column, String parameter,
            List<String> values, boolean hasPrevious) {
        if (values.isEmpty()) return hasPrevious;
        if (hasPrevious) where.append(" OR ");
        where.append(alias).append('.').append(column).append(" IN (:").append(parameter).append(')');
        parameters.addValue(parameter, values);
        return true;
    }

    private void appendFilters(StringBuilder where, MapSqlParameterSource parameters, ValidatedMetricQuery query, String alias) {
        for (int index = 0; index < query.filters().size(); index++) {
            ValidatedMetricQuery.Filter filter = query.filters().get(index);
            String column = filterColumn(filter.field(), alias);
            String parameter = "filter" + index;
            if (filter.operator() == ValidatedMetricQuery.Operator.EQ) {
                where.append(" AND ").append(column).append(" = :").append(parameter);
                parameters.addValue(parameter, filter.values().getFirst());
            } else {
                where.append(" AND ").append(column).append(" IN (:").append(parameter).append(')');
                parameters.addValue(parameter, filter.values());
            }
        }
    }

    private void appendRootFilters(
            StringBuilder where,
            MapSqlParameterSource parameters,
            ValidatedMetricQuery query,
            String alias) {
        for (int index = 0; index < query.filters().size(); index++) {
            ValidatedMetricQuery.Filter filter = query.filters().get(index);
            String parameter = "filter" + index;
            if (filter.field() == MetricFilterField.PAYMENT_MONTH) {
                where.append(" AND EXISTS (SELECT 1 FROM contract_execution_line filtered_line ")
                        .append("WHERE filtered_line.contract_id = ").append(alias).append(".id ")
                        .append("AND filtered_line.active = TRUE AND filtered_line.payment_status = 'PAID' ")
                        .append("AND filtered_line.actual_payment_date <= :asOfDate ")
                        .append("AND DATE_FORMAT(filtered_line.actual_payment_date, '%Y-%m') = :").append(parameter).append(')');
                parameters.addValue(parameter, filter.values().getFirst());
                continue;
            }
            String column = filterColumn(filter.field(), alias);
            if (filter.operator() == ValidatedMetricQuery.Operator.EQ) {
                where.append(" AND ").append(column).append(" = :").append(parameter);
                parameters.addValue(parameter, filter.values().getFirst());
            } else {
                where.append(" AND ").append(column).append(" IN (:").append(parameter).append(')');
                parameters.addValue(parameter, filter.values());
            }
        }
    }

    private String filterColumn(MetricFilterField field, String alias) {
        return switch (field) {
            case PRIMARY_CATEGORY -> alias + ".primary_category_code";
            case CONTRACT_STATUS -> alias + ".contract_status_code";
            case PAYMENT_MONTH -> "DATE_FORMAT(l.actual_payment_date, '%Y-%m')";
        };
    }

    private String paymentMonthCondition(ValidatedMetricQuery query, String lineAlias) {
        for (int index = 0; index < query.filters().size(); index++) {
            if (query.filters().get(index).field() == MetricFilterField.PAYMENT_MONTH) {
                return " AND DATE_FORMAT(" + lineAlias + ".actual_payment_date, '%Y-%m') = :filter" + index;
            }
        }
        return "";
    }

    private CursorExpressions cursorExpressions(MetricPlan plan) {
        return switch (plan) {
            case BUDGET_ANNUAL_EXPECTED, BUDGET_QUARTER_PLANNED -> new CursorExpressions("p.project_name", "p.id");
            case BUDGET_PROJECT_PAID -> new CursorExpressions("p.project_name", "a.id");
            case CONTRACT_TOTAL, CONTRACT_EXPOSURE -> new CursorExpressions("c.name", "c.id");
            case CONTRACT_PAYABLE, CONTRACT_ACCRUAL, CONTRACT_PAID -> new CursorExpressions("c.name", "l.id");
            case INCIDENT_ESTIMATED_IMPACT -> new CursorExpressions("b.title", "b.id");
        };
    }

    private record Source(String from, String scopeAlias) { }

    private record RootSource(String table, String alias) { }

    private record CursorExpressions(String subjectLabel, String rowId) { }

    public record CompiledSql(String sql, MapSqlParameterSource parameters) { }
}
