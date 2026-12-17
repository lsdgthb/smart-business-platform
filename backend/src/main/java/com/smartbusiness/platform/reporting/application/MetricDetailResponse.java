package com.smartbusiness.platform.reporting.application;

import java.time.Instant;
import java.util.List;

import com.smartbusiness.platform.common.money.MoneyCents;

/** Bounded source-row trace for a registered metric; it repeats aggregate interpretation metadata. */
public record MetricDetailResponse(
        String metricId,
        String unit,
        String calculation,
        List<String> sources,
        String definitionVersion,
        Instant asOf,
        ScopeSummary scope,
        MetricQueryResponse.AppliedMetricQuery appliedQuery,
        List<Row> rows,
        MoneyCents selectedTotalCents,
        MetricDataState dataState,
        boolean hasNext,
        String nextCursor) {

    public MetricDetailResponse {
        sources = List.copyOf(sources);
        rows = List.copyOf(rows);
        if (hasNext && (nextCursor == null || nextCursor.isBlank())) {
            throw new IllegalArgumentException("A continuation cursor is required when another page exists");
        }
        if (!hasNext) nextCursor = null;
    }

    public record Row(
            String id,
            String subjectId,
            String subjectLabel,
            String period,
            MoneyCents amountCents,
            boolean isEstimated) { }
}
