package com.smartbusiness.platform.budget.api;

import java.util.List;

import com.smartbusiness.platform.budget.application.BudgetDetailProjectCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;

/** Strict HTTP body for the month-free detail-model batch endpoint. */
public record BudgetDetailProjectBatchSaveRequest(
        @NotEmpty List<@Valid BudgetDetailProjectCommand> items) {
}
