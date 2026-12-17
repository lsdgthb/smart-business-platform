package com.smartbusiness.platform.reporting.application;

import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import com.smartbusiness.platform.common.money.MoneyCents;
import com.smartbusiness.platform.common.time.BusinessClock;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import com.smartbusiness.platform.reporting.domain.MetricRegistry;
import com.smartbusiness.platform.reporting.infrastructure.MetricSqlCompiler;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MetricQueryServiceTest {

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Test
    void overviewIsolatesOneMetricYearDatabaseFailureWithoutRewritingOtherYearsOrMetrics() throws Exception {
        MetricRegistry registry = new MetricRegistry();
        MetricSqlCompiler compiler = mock(MetricSqlCompiler.class);
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        MapSqlParameterSource parameters = new MapSqlParameterSource();

        when(compiler.aggregate(any(), any(), any())).thenAnswer(invocation -> {
            ValidatedMetricQuery query = invocation.getArgument(0);
            return new MetricSqlCompiler.CompiledSql(key("aggregate", query), parameters);
        });
        when(compiler.total(any(), any(), any())).thenAnswer(invocation -> {
            ValidatedMetricQuery query = invocation.getArgument(0);
            return new MetricSqlCompiler.CompiledSql(key("total", query), parameters);
        });
        when(compiler.state(any(), any(), any())).thenAnswer(invocation -> {
            ValidatedMetricQuery query = invocation.getArgument(0);
            return new MetricSqlCompiler.CompiledSql(key("state", query), parameters);
        });
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    String sql = invocation.getArgument(0);
                    if (sql.equals("total|BUDGET_ANNUAL_EXPECTED|2025")) {
                        throw new DataAccessResourceFailureException("isolated fixture failure");
                    }
                    RowMapper mapper = invocation.getArgument(2);
                    ResultSet resultSet = mock(ResultSet.class);
                    if (sql.startsWith("total|")) {
                        when(resultSet.getObject("amount_cents")).thenReturn(12_345L);
                    } else {
                        when(resultSet.getLong("database_record_count")).thenReturn(1L);
                        when(resultSet.getLong("scoped_record_count")).thenReturn(1L);
                        when(resultSet.getLong("estimated_record_count")).thenReturn(1L);
                    }
                    return mapper.mapRow(resultSet, 0);
                });

        BusinessClock clock = new BusinessClock(Clock.fixed(
                Instant.parse("2026-12-14T00:00:00Z"), ZoneOffset.UTC));
        MetricQueryService service = new MetricQueryService(registry, compiler, jdbc, clock);

        ReportingOverview overview = service.overview(
                2026, DataScopeContext.all(), Set.of("BUDGET_VIEW"));

        MetricQueryResponse annual = metric(overview, "BUDGET_ANNUAL_EXPECTED");
        assertEquals(MetricDataState.REQUEST_FAILED, yearPoint(annual, 2025).dataState());
        assertEquals(null, yearPoint(annual, 2025).amountCents());
        assertEquals(MetricDataState.READY, yearPoint(annual, 2024).dataState());
        assertEquals(MoneyCents.of(12_345L), yearPoint(annual, 2024).amountCents());
        assertEquals(MetricDataState.READY,
                yearPoint(metric(overview, "BUDGET_QUARTER_PLANNED"), 2025).dataState());
    }

    private static String key(String operation, ValidatedMetricQuery query) {
        return operation + "|" + query.definition().id().name() + "|" + query.year();
    }

    private static MetricQueryResponse metric(ReportingOverview overview, String metricId) {
        return overview.metrics().stream().filter(metric -> metric.metricId().equals(metricId)).findFirst().orElseThrow();
    }

    private static MetricQueryResponse.YearPoint yearPoint(MetricQueryResponse metric, int year) {
        return metric.yearSeries().stream().filter(point -> point.year() == year).findFirst().orElseThrow();
    }
}
