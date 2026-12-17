package com.smartbusiness.platform.budget.infrastructure;

import java.util.List;

import com.smartbusiness.platform.iam.authorization.DataScopeContext;

/** Server-built seek-pagination and scope parameters; client data never becomes an SQL identifier. */
public record BudgetQueryParameters(
        int year,
        int limit,
        String cursorProjectName,
        String cursorId,
        boolean allScope,
        List<String> departmentIds,
        List<String> businessGroupIds,
        List<String> ownerIds) {

    public static BudgetQueryParameters of(
            int year,
            int limit,
            String cursorProjectName,
            String cursorId,
            DataScopeContext scope) {
        return new BudgetQueryParameters(year, limit, cursorProjectName, cursorId, scope.isAll(),
                scope.departmentIds().stream().map(Object::toString).sorted().toList(),
                scope.businessGroupIds().stream().map(Object::toString).sorted().toList(),
                scope.ownerIds().stream().map(Object::toString).sorted().toList());
    }
}
