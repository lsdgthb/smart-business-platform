package com.smartbusiness.platform.contract.application;

import java.util.List;

import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.RequestHash;

/** Trusted write command created by the controller after it validates the URL year and retry key. */
public record ContractBatchSaveCommand(
        int year,
        List<ContractUpsertCommand> items,
        IdempotencyKey idempotencyKey,
        RequestHash requestHash,
        long submittedEditableCellCount,
        boolean clauseLedger) {

    public ContractBatchSaveCommand(
            int year, List<ContractUpsertCommand> items, IdempotencyKey idempotencyKey,
            RequestHash requestHash, long submittedEditableCellCount) {
        this(year, items, idempotencyKey, requestHash, submittedEditableCellCount, false);
    }

    public ContractBatchSaveCommand {
        items = items == null ? List.of() : List.copyOf(items);
        if (submittedEditableCellCount < 0) {
            throw new IllegalArgumentException("Submitted editable cell count cannot be negative");
        }
    }
}
