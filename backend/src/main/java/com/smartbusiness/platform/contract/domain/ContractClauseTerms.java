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
        LocalDate paymentDate,
        MoneyCents accrualTaxAmountCents,
        MoneyCents accrualAmountExcludingTaxCents) {

    public ContractClauseTerms {
        // 计提金额（不含税） = 计提金额（含税） − 计提税额，由服务端统一计算。
        if (accrualAmountCents != null && accrualTaxAmountCents != null) {
            if (accrualTaxAmountCents.value() > accrualAmountCents.value()) {
                throw new IllegalArgumentException("Accrual tax cannot exceed the tax-inclusive accrual amount");
            }
            accrualAmountExcludingTaxCents = MoneyCents.of(accrualAmountCents.value() - accrualTaxAmountCents.value());
        } else if (accrualAmountCents != null && accrualAmountExcludingTaxCents == null) {
            accrualAmountExcludingTaxCents = accrualAmountCents;
        }
    }

    /** Legacy seven-argument form without accrual tax facts. */
    public ContractClauseTerms(
            String text, MoneyCents payableAmountCents, AccrualStatus accrualStatus, LocalDate accrualDate,
            MoneyCents accrualAmountCents, ClausePaymentStatus paymentStatus, LocalDate paymentDate) {
        this(text, payableAmountCents, accrualStatus, accrualDate, accrualAmountCents, paymentStatus, paymentDate, null, null);
    }

    public enum AccrualStatus { ACCRUED, PAID }

    public enum ClausePaymentStatus { PAID, ACCRUED, NOT_REQUIRED }
}
