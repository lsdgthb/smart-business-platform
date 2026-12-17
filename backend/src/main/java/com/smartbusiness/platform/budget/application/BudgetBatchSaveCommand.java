package com.smartbusiness.platform.budget.application;

import java.util.List;

import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.RequestHash;

/** Trusted aggregate save command built by the HTTP adapter from path, request body, and retry metadata. */
public record BudgetBatchSaveCommand(
        int year,
        List<BudgetProjectCommand> items,
        IdempotencyKey idempotencyKey,
        RequestHash requestHash,
        long submittedEditableCellCount) {

    public BudgetBatchSaveCommand {
        items = items == null ? List.of() : List.copyOf(items);
        if (submittedEditableCellCount < 0) {
            throw new IllegalArgumentException("Submitted editable cell count cannot be negative");
        }
    }
}
