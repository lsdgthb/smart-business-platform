package com.smartbusiness.platform.budget.application;

import java.util.List;

/** Successful atomic budget save, including non-blocking financial consistency warnings. */
public record BudgetBatchSaveResponse(List<BudgetProjectItem> items, List<BudgetWarning> warnings) {

    public BudgetBatchSaveResponse {
        items = List.copyOf(items);
        warnings = List.copyOf(warnings);
    }
}
