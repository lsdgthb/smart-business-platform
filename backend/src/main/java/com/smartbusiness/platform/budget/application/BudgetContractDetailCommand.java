package com.smartbusiness.platform.budget.application;

import java.time.LocalDate;
import java.util.UUID;

import com.smartbusiness.platform.common.money.MoneyCents;

/** One month-free budget contract detail submitted to the detail-model endpoint. */
public record BudgetContractDetailCommand(
        UUID id,
        Long version,
        int contractFiscalYear,
        UUID contractId,
        String paymentStatusCode,
        LocalDate paymentDate,
        MoneyCents paymentAmountCents,
        MoneyCents taxAmountCents,
        MoneyCents writeOffAmountCents,
        LocalDate writeOffDate,
        String executionRemarks,
        Boolean active) {

    public BudgetContractDetailCommand {
        if (id == null && version != null) {
            throw new IllegalArgumentException("New budget contract details cannot supply a version");
        }
        if (id != null && (version == null || version < 0)) {
            throw new IllegalArgumentException("Existing budget contract details require a nonnegative version");
        }
        if (id == null && Boolean.FALSE.equals(active)) {
            throw new IllegalArgumentException("New budget contract details must be active");
        }
        if (contractFiscalYear < 1000 || contractFiscalYear > 9999) {
            throw new IllegalArgumentException("Contract fiscal year must contain four digits");
        }
        if (contractId == null || paymentStatusCode == null || paymentStatusCode.isBlank()) {
            throw new IllegalArgumentException("A budget contract detail needs a contract and payment status");
        }
    }

    public boolean isActive() {
        return active == null || active;
    }
}
