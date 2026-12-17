package com.smartbusiness.platform.reporting.application;

import java.time.Instant;
import java.util.List;

/** Overview envelope with a stable five-year comparison window around the selected year. */
public record ReportingOverview(
        int year,
        List<Integer> comparisonYears,
        Instant asOf,
        ScopeSummary scope,
        List<MetricQueryResponse> metrics) {
    public ReportingOverview {
        comparisonYears = List.copyOf(comparisonYears);
        metrics = List.copyOf(metrics);
    }
}
