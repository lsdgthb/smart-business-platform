package com.smartbusiness.platform.contract.infrastructure;

import com.smartbusiness.platform.contract.application.ContractFilter;

/** Mapper parameters for one bounded, whitelisted filter-candidate query. */
public record ContractFilterValuesParameters(ContractQueryParameters query, ContractFilter.Field field) {

    public int year() { return query.year(); }
    public java.util.List<ContractFilter> filters() { return query.filters(); }
    public boolean allScope() { return query.allScope(); }
    public java.util.List<String> departmentIds() { return query.departmentIds(); }
    public java.util.List<String> businessGroupIds() { return query.businessGroupIds(); }
    public java.util.List<String> ownerIds() { return query.ownerIds(); }
}
