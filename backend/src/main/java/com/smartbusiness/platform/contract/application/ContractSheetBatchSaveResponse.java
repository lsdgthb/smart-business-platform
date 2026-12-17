package com.smartbusiness.platform.contract.application;

import java.util.List;

/** Replayable result of an atomic batch save. */
public record ContractSheetBatchSaveResponse(List<ContractSheetItem> items) {
    public ContractSheetBatchSaveResponse {
        items = List.copyOf(items);
    }
}
