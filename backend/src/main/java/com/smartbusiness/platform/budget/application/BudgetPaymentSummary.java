package com.smartbusiness.platform.budget.application;

import com.smartbusiness.platform.common.money.MoneyCents;

/** Read-only project aggregation sourced only from active payment-allocation rows. */
public record BudgetPaymentSummary(MoneyCents allocatedPaymentCents) {
}
