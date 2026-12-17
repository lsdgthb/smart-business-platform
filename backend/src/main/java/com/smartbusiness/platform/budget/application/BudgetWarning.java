package com.smartbusiness.platform.budget.application;

import java.util.UUID;

/** Safe, structured save warning that does not prevent an OPEN fiscal-year write. */
public record BudgetWarning(String code, String message, UUID projectId) {
}
