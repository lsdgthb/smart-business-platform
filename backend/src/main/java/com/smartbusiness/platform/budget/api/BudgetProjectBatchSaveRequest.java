package com.smartbusiness.platform.budget.api;

import java.util.List;

import com.smartbusiness.platform.budget.application.BudgetProjectCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;

/** HTTP body for an atomic, idempotent budget aggregate save. */
public record BudgetProjectBatchSaveRequest(
        @NotEmpty List<@Valid BudgetProjectCommand> items) {
}
