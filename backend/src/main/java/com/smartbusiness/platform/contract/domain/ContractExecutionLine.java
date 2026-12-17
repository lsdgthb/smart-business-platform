package com.smartbusiness.platform.contract.domain;

import java.time.LocalDate;
import java.util.UUID;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.smartbusiness.platform.common.money.MoneyCents;

/** Persisted actual-payment child; it is deliberately independent from future budget allocations. */
public record ContractExecutionLine(
        UUID id,
        @JsonSerialize(using = ToStringSerializer.class) long version,
        int sortOrder,
        String paymentStageCode,
        PaymentStatus paymentStatus,
        LocalDate expectedPaymentDate,
        LocalDate actualPaymentDate,
        MoneyCents paymentAmountCents,
        MoneyCents taxIncludedAmountCents,
        MoneyCents taxExcludedAmountCents,
        MoneyCents inputTaxAmountCents,
        boolean active,
        ContractClauseTerms clause,
        String calculatedInputTaxAmountCents) {
}
