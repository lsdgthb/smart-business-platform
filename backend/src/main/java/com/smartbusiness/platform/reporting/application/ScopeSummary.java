package com.smartbusiness.platform.reporting.application;

import java.util.List;

import com.smartbusiness.platform.iam.authorization.DataScopeContext;

/** Serializable summary of the actual server-derived scope used for a query. */
public record ScopeSummary(
        String kind,
        List<String> departmentIds,
        List<String> businessGroupIds,
        List<String> ownerIds) {

    public static ScopeSummary from(DataScopeContext scope) {
        return new ScopeSummary(
                scope.summaryKind().name(),
                scope.departmentIds().stream().map(Object::toString).sorted().toList(),
                scope.businessGroupIds().stream().map(Object::toString).sorted().toList(),
                scope.ownerIds().stream().map(Object::toString).sorted().toList());
    }
}
