package com.smartbusiness.platform.budget.application;

import java.time.LocalDate;
import java.util.UUID;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.smartbusiness.platform.common.money.MoneyCents;

/** Persisted detail facts plus server-owned formula and scope-filtered contract display data. */
public record BudgetContractDetailItem(
        UUID id,
        @JsonSerialize(using = ToStringSerializer.class) long version,
        int contractFiscalYear,
        UUID contractId,
        String paymentStatusCode,
        LocalDate paymentDate,
        MoneyCents paymentAmountCents,
        MoneyCents taxAmountCents,
        MoneyCents paymentAmountExcludingTaxCents,
        MoneyCents writeOffAmountCents,
        LocalDate writeOffDate,
        MoneyCents includedInAnnualBudgetCents,
        String executionRemarks,
        boolean active,
        String contractDisplayStatus,
        String contractNumber,
        String contractName) {
}
