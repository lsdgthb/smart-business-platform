package com.smartbusiness.platform.budget.application;

import java.util.UUID;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.smartbusiness.platform.common.money.MoneyCents;

/** Persisted monthly budget arrangement, intentionally without actual-payment facts. */
public record BudgetMonthlyDetailItem(
        UUID id,
        @JsonSerialize(using = ToStringSerializer.class) long version,
        String monthCode,
        UUID contractId,
        MoneyCents plannedAmountCents,
        boolean active) {
}
