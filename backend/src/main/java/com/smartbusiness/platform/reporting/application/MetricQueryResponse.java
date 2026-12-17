package com.smartbusiness.platform.reporting.application;

import java.time.Instant;
import java.util.List;

import com.smartbusiness.platform.common.money.MoneyCents;

/** Safe aggregate response with the metric definition context needed to interpret it. */
public record MetricQueryResponse(
        String metricId,
        String unit,
        String calculation,
        List<String> sources,
        String definitionVersion,
        Instant asOf,
        ScopeSummary scope,
        AppliedMetricQuery appliedQuery,
        List<Row> rows,
        MetricDataState dataState,
        List<YearPoint> yearSeries) {

    public MetricQueryResponse {
        sources = List.copyOf(sources);
        rows = List.copyOf(rows);
        yearSeries = List.copyOf(yearSeries);
    }

    public record AppliedMetricQuery(int year, String groupBy, List<AppliedFilter> filters, int limit) {
        public AppliedMetricQuery { filters = List.copyOf(filters); }
    }

    public record AppliedFilter(String field, String operator, List<String> values) {
        public AppliedFilter { values = List.copyOf(values); }
    }

    public record Row(String group, MoneyCents amountCents) { }

    public record YearPoint(int year, MoneyCents amountCents, MetricDataState dataState) { }
}
