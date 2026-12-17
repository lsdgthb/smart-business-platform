package com.smartbusiness.platform.reporting.domain;

import java.util.List;
import java.util.Set;

/** Immutable business definition and security contract for one registered metric. */
public record MetricDefinition(
        MetricId id,
        MetricPlan plan,
        String requiredPermission,
        MetricDimension defaultDimension,
        Set<MetricDimension> allowedDimensions,
        Set<MetricFilterField> allowedFilters,
        String unit,
        String calculation,
        List<String> sources,
        String version) {

    public MetricDefinition {
        allowedDimensions = Set.copyOf(allowedDimensions);
        allowedFilters = Set.copyOf(allowedFilters);
        sources = List.copyOf(sources);
    }
}
