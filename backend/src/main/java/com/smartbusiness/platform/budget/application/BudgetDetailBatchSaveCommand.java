package com.smartbusiness.platform.budget.application;

import java.util.List;

import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.RequestHash;

/** Trusted transport command for a detail-model aggregate batch. */
public record BudgetDetailBatchSaveCommand(
        int year,
        List<BudgetDetailProjectCommand> items,
        IdempotencyKey idempotencyKey,
        RequestHash requestHash,
        long submittedEditableCellCount) {

    public BudgetDetailBatchSaveCommand {
        items = items == null ? List.of() : List.copyOf(items);
        if (submittedEditableCellCount < 0) {
            throw new IllegalArgumentException("Submitted editable cell count cannot be negative");
        }
    }
}
