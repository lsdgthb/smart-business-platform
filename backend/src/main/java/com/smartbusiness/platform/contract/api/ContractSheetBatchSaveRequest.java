package com.smartbusiness.platform.contract.api;

import java.util.List;

import com.smartbusiness.platform.contract.application.ContractUpsertCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;

/** HTTP body for one atomic contract-sheet save. The year and idempotency key come from the request path/header. */
public record ContractSheetBatchSaveRequest(
        @NotEmpty List<@Valid ContractUpsertCommand> items) {
}
