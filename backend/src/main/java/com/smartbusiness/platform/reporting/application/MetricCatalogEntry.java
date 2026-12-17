package com.smartbusiness.platform.reporting.application;

import java.util.List;

/** Safe registered-metric metadata exposed only after the caller's source permission is checked. */
public record MetricCatalogEntry(
        String metricId,
        String unit,
        String calculation,
        List<String> sources,
        String definitionVersion,
        List<String> allowedDimensions,
        List<String> allowedFilters) {
    public MetricCatalogEntry {
        sources = List.copyOf(sources);
        allowedDimensions = List.copyOf(allowedDimensions);
        allowedFilters = List.copyOf(allowedFilters);
    }
}
