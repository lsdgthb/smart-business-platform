package com.smartbusiness.platform.reporting.application;

import java.time.Instant;
import java.util.List;

/**
 * Deliberately small reporting DSL. It contains identifiers and literals, never SQL fragments,
 * table names, result expressions, sort clauses, joins, or client-provided scope.
 */
public record RestrictedMetricQuery(
        String metricId,
        int year,
        String groupBy,
        List<MetricFilter> filters,
        Integer limit,
        Instant asOf,
        String cursor) {
    public RestrictedMetricQuery {
        filters = filters == null ? List.of() : List.copyOf(filters);
    }
}
