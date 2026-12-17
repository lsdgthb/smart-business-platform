package com.smartbusiness.platform.budget.application;

import java.util.UUID;

import com.smartbusiness.platform.common.money.MoneyCents;

/** One editable monthly arrangement; it deliberately contains no actual-payment status, date, or amount. */
public record BudgetMonthlyDetailCommand(
        UUID id,
        Long version,
        String monthCode,
        UUID contractId,
        MoneyCents plannedAmountCents,
        Boolean active) {

    public BudgetMonthlyDetailCommand {
        if (id == null && version != null) {
            throw new IllegalArgumentException("New budget monthly details cannot supply a version");
        }
        if (id != null && (version == null || version < 0)) {
            throw new IllegalArgumentException("Existing budget monthly details require a nonnegative version");
        }
        if (id == null && Boolean.FALSE.equals(active)) {
            throw new IllegalArgumentException("New budget monthly details must be active");
        }
        if (monthCode == null || monthCode.isBlank() || contractId == null) {
            throw new IllegalArgumentException("A budget monthly detail needs a month and contract");
        }
    }

    public boolean isActive() {
        return active == null || active;
    }
}
