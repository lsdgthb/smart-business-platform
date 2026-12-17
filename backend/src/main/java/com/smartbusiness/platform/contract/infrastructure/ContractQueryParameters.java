package com.smartbusiness.platform.contract.infrastructure;

import java.util.List;

import com.smartbusiness.platform.contract.application.ContractFilter;
import com.smartbusiness.platform.contract.application.ContractSheetQuery;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;

/** Mapper parameter object made only from a validated query and server-derived data scope. */
public record ContractQueryParameters(
        Integer year,
        List<ContractFilter> filters,
        ContractSheetQuery.ContractSort sort,
        Object cursorSortValue,
        String cursorId,
        int limit,
        boolean allScope,
        List<String> departmentIds,
        List<String> businessGroupIds,
        List<String> ownerIds,
        boolean excludePending,
        String searchName,
        String searchNumber) {

    public static ContractQueryParameters of(
            int year,
            List<ContractFilter> filters,
            ContractSheetQuery.ContractSort sort,
            String cursorSortValue,
            String cursorId,
            int limit,
            DataScopeContext scope) {
        return create(year, filters, sort, cursorSortValue, cursorId, limit, scope, false, null, null);
    }

    public static ContractQueryParameters forBudgetOptions(
            int year,
            List<ContractFilter> filters,
            ContractSheetQuery.ContractSort sort,
            int limit,
            DataScopeContext scope) {
        return create(year, filters, sort, null, null, limit, scope, true, null, null);
    }

    public static ContractQueryParameters forLibrary(
            Integer year,
            List<ContractFilter> filters,
            ContractSheetQuery.ContractSort sort,
            Object cursorSortValue,
            String cursorId,
            int limit,
            DataScopeContext scope,
            boolean budgetOptions,
            String searchName,
            String searchNumber) {
        return create(year, filters, sort, cursorSortValue, cursorId, limit, scope, budgetOptions, searchName, searchNumber);
    }

    private static ContractQueryParameters create(
            Integer year,
            List<ContractFilter> filters,
            ContractSheetQuery.ContractSort sort,
            Object cursorSortValue,
            String cursorId,
            int limit,
            DataScopeContext scope,
            boolean excludePending,
            String searchName,
            String searchNumber) {
        return new ContractQueryParameters(year, filters, sort, cursorSortValue, cursorId, limit, scope.isAll(),
                scope.departmentIds().stream().map(Object::toString).sorted().toList(),
                scope.businessGroupIds().stream().map(Object::toString).sorted().toList(),
                scope.ownerIds().stream().map(Object::toString).sorted().toList(), excludePending, searchName, searchNumber);
    }
}
