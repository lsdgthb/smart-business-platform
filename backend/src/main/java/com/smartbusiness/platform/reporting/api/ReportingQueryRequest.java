package com.smartbusiness.platform.reporting.api;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.smartbusiness.platform.reporting.application.MetricFilter;
import com.smartbusiness.platform.reporting.application.RestrictedMetricQuery;

/** HTTP shape for the closed reporting DSL. Unknown properties are rejected before execution. */
@JsonIgnoreProperties(ignoreUnknown = false)
public record ReportingQueryRequest(
        String metricId,
        int year,
        String groupBy,
        List<Filter> filters,
        Integer limit,
        Instant asOf,
        String cursor) {

    public ReportingQueryRequest {
        filters = filters == null ? List.of() : List.copyOf(filters);
    }

    public RestrictedMetricQuery toQuery() {
        return new RestrictedMetricQuery(metricId, year, groupBy,
                filters.stream().map(filter -> new MetricFilter(filter.field(), filter.operator(), filter.values())).toList(),
                limit, asOf, cursor);
    }

    @JsonAnySetter
    public void rejectUnknownProperty(String property, Object value) {
        throw new IllegalArgumentException("Unknown reporting query property: " + property);
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Filter(String field, String operator, List<String> values) {
        public Filter { values = values == null ? List.of() : List.copyOf(values); }

        @JsonAnySetter
        public void rejectUnknownProperty(String property, Object value) {
            throw new IllegalArgumentException("Unknown reporting filter property: " + property);
        }
    }
}
