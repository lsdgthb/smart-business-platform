package com.smartbusiness.platform.contract.infrastructure;

import java.util.List;

import com.smartbusiness.platform.iam.authorization.DataScopeContext;

/** Server-derived key and data-scope parameters for resolving linked contract display facts. */
public record ContractDisplayQueryParameters(
        List<ContractKey> keys,
        boolean allScope,
        List<String> departmentIds,
        List<String> businessGroupIds,
        List<String> ownerIds) {

    public ContractDisplayQueryParameters {
        keys = List.copyOf(keys);
        if (keys.size() > 500) {
            throw new IllegalArgumentException("Contract display queries are limited to 500 keys");
        }
    }

    public static ContractDisplayQueryParameters of(List<ContractKey> keys, DataScopeContext scope) {
        return new ContractDisplayQueryParameters(keys, scope.isAll(),
                scope.departmentIds().stream().map(Object::toString).sorted().toList(),
                scope.businessGroupIds().stream().map(Object::toString).sorted().toList(),
                scope.ownerIds().stream().map(Object::toString).sorted().toList());
    }

    public record ContractKey(int fiscalYear, String contractId) {
    }
}
