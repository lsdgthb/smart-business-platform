package com.smartbusiness.platform.reporting.application;

import java.util.List;

/** Input-shaped value object; interpretation is deferred to the registry validator. */
public record MetricFilter(String field, String operator, List<String> values) {
    public MetricFilter {
        values = values == null ? List.of() : List.copyOf(values);
    }
}
