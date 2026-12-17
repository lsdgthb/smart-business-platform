package com.smartbusiness.platform.budget.infrastructure;

import java.util.List;

import com.smartbusiness.platform.iam.authorization.DataScopeContext;

/** Server-owned target search parameters; source identity and scope never come from client filters. */
public record PaymentAllocationTargetQueryParameters(
        int contractYear,
        String contractId,
        String search,
        int limit,
        String cursorProjectName,
        String cursorDetailId,
        boolean allScope,
        List<String> departmentIds,
        List<String> businessGroupIds,
        List<String> ownerIds) {

    public static PaymentAllocationTargetQueryParameters of(
            int contractYear,
            String contractId,
            String search,
            int limit,
            String cursorProjectName,
            String cursorDetailId,
            DataScopeContext scope) {
        return new PaymentAllocationTargetQueryParameters(
                contractYear, contractId, search, limit, cursorProjectName, cursorDetailId, scope.isAll(),
                scope.departmentIds().stream().map(Object::toString).sorted().toList(),
                scope.businessGroupIds().stream().map(Object::toString).sorted().toList(),
                scope.ownerIds().stream().map(Object::toString).sorted().toList());
    }
}
