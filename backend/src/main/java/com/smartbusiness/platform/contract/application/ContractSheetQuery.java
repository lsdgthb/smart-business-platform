package com.smartbusiness.platform.contract.application;

import java.util.List;

/** Internal, normalized query that can only carry the approved sheet DSL. */
public record ContractSheetQuery(String cursor, int limit, List<ContractFilter> filters, List<ContractSort> sort) {

    public ContractSheetQuery {
        if (cursor != null && cursor.length() > 2_048) {
            throw new IllegalArgumentException("Contract cursor exceeds the maximum length");
        }
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Contract query limit must be between 1 and 100");
        }
        filters = filters == null ? List.of() : List.copyOf(filters);
        sort = sort == null ? List.of() : List.copyOf(sort);
        if (filters.size() > 20 || sort.size() > 1) {
            throw new IllegalArgumentException("Contract query exceeds filter or sort limits");
        }
    }

    public record ContractSort(Field field, Direction direction) {
        public enum Field { GROUP_SERIAL, YEAR, CONTRACT_NUMBER, NAME, EXPIRATION_DATE, ACTIVE }
        public enum Direction { ASC, DESC }
    }
}
