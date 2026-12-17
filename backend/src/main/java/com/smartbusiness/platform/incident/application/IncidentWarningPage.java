package com.smartbusiness.platform.incident.application;

import java.util.List;

/** Scope-filtered automatic warning page and an explicit successful-check state. */
public record IncidentWarningPage(
        List<IncidentWarning> items,
        int page,
        int pageSize,
        long total,
        boolean hasNext,
        CheckState checkState) {

    public IncidentWarningPage {
        items = List.copyOf(items);
    }

    public enum CheckState { RESULTS, NO_WARNINGS, NO_RULE_RESULTS }
}
