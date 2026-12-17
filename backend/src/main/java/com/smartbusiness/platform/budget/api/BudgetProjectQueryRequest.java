package com.smartbusiness.platform.budget.api;

/** Closed query surface: only server-bounded page sizes and opaque continuation cursors are accepted. */
public record BudgetProjectQueryRequest(String cursor, Integer limit) {

    public int effectiveLimit() {
        return limit == null ? 50 : limit;
    }
}
