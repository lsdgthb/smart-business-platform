package com.smartbusiness.platform.budget.application;

import java.util.List;

/** Project-boundary page. Monthly details are never split into separate top-level rows. */
public record BudgetProjectPage(List<BudgetProjectItem> items, Page page) {

    public BudgetProjectPage {
        items = List.copyOf(items);
    }

    /** The opaque cursor is signed and bound to the authenticated user's visible scope. */
    public record Page(int limit, String nextCursor, boolean hasNext) {
    }
}
