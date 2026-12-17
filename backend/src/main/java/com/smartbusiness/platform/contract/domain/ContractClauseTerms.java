package com.smartbusiness.platform.contract.domain;

import java.time.LocalDate;

import com.smartbusiness.platform.common.money.MoneyCents;

/** Business terms on one payment clause. Actual-payment projections remain available to existing readers. */
public record ContractClauseTerms(
        String text,
        MoneyCents payableAmountCents,
        AccrualStatus accrualStatus,
        LocalDate accrualDate,
        MoneyCents accrualAmountCents,
        ClausePaymentStatus paymentStatus,
        LocalDate paymentDate) {

    public enum AccrualStatus { ACCRUED, PAID }

    public enum ClausePaymentStatus { PAID, ACCRUED, NOT_REQUIRED }
}
