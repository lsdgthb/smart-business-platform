package com.smartbusiness.platform.incident.application;

import java.util.List;

/** Stable, scope-filtered page with a total calculated from the same predicate as the data query. */
public record IncidentPage(
        List<BusinessIncident> items,
        int page,
        int pageSize,
        long total,
        boolean hasNext) {
    public IncidentPage { items = List.copyOf(items); }
}
