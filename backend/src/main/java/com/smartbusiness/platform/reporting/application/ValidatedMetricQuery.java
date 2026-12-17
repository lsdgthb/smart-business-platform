package com.smartbusiness.platform.reporting.application;

import java.util.List;

import com.smartbusiness.platform.reporting.domain.MetricDefinition;
import com.smartbusiness.platform.reporting.domain.MetricDimension;
import com.smartbusiness.platform.reporting.domain.MetricFilterField;

/** Internal query after every client token has been mapped to a server-owned enum. */
public record ValidatedMetricQuery(
        MetricDefinition definition,
        int year,
        MetricDimension dimension,
        List<Filter> filters,
        int limit) {
    public ValidatedMetricQuery { filters = List.copyOf(filters); }

    public record Filter(MetricFilterField field, Operator operator, List<String> values) {
        public Filter { values = List.copyOf(values); }
    }

    public enum Operator { EQ, IN }
}
