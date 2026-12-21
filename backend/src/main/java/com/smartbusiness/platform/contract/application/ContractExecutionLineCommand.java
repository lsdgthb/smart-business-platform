package com.smartbusiness.platform.contract.application;

import java.time.LocalDate;
import java.util.UUID;
import java.util.regex.Pattern;

import com.smartbusiness.platform.common.money.MoneyCents;
import com.smartbusiness.platform.contract.domain.ContractClauseTerms;
import com.smartbusiness.platform.contract.domain.PaymentStatus;

/** One mutable child of a contract aggregate. Monetary API values are always cent strings. */
public record ContractExecutionLineCommand(
        UUID id,
        Long version,
        int sortOrder,
        String paymentStatus,
        String paymentStageCode,
        LocalDate actualPaymentDate,
        MoneyCents paymentAmountCents,
        MoneyCents taxIncludedAmountCents,
        MoneyCents taxExcludedAmountCents,
        MoneyCents inputTaxAmountCents,
        LocalDate expectedPaymentDate,
        Boolean active,
        ContractClauseTerms clause) {

    private static final Pattern CENTS = Pattern.compile("(?:0|[1-9]\\d*)");

    public ContractExecutionLineCommand {
        if (id == null && version != null) {
            throw new IllegalArgumentException("New execution lines cannot supply a version");
        }
        if (id != null && (version == null || version < 0)) {
            throw new IllegalArgumentException("Existing execution lines require a nonnegative version");
        }
        if (id == null && Boolean.FALSE.equals(active)) {
            throw new IllegalArgumentException("New execution lines must be active");
        }
        if (sortOrder < 0 || sortOrder > 1_000_000) {
            throw new IllegalArgumentException("Execution-line sort order is invalid");
        }
        if (clause != null) {
            if (paymentStatus != null || actualPaymentDate != null || paymentAmountCents != null) {
                throw new IllegalArgumentException("A clause cannot submit legacy actual-payment fields");
            }
            boolean paid = clause.paymentStatus() == ContractClauseTerms.ClausePaymentStatus.PAID;
            paymentStatus = (paid ? PaymentStatus.PAID : PaymentStatus.UNPAID).name();
            actualPaymentDate = paid ? clause.paymentDate() : null;
            paymentAmountCents = paid ? taxIncludedAmountCents : null;
            if (taxIncludedAmountCents != null && inputTaxAmountCents != null) {
                // 新口径：用户录入支付金额（含税）与税额，不含税金额由服务端计算。
                long tax = inputTaxAmountCents.value();
                if (tax > taxIncludedAmountCents.value()) {
                    throw new IllegalArgumentException("Input tax cannot exceed the tax-inclusive payment amount");
                }
                taxExcludedAmountCents = MoneyCents.of(taxIncludedAmountCents.value() - tax);
            } else if (taxIncludedAmountCents != null && taxExcludedAmountCents != null) {
                long tax = taxIncludedAmountCents.value() - taxExcludedAmountCents.value();
                // The legacy projected amount is unsigned. The new read field preserves the signed difference.
                inputTaxAmountCents = tax >= 0 ? MoneyCents.of(tax) : null;
            }
        }
        PaymentStatus status;
        try {
            status = PaymentStatus.valueOf(paymentStatus);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Payment status must be PAID or UNPAID", exception);
        }
        if (status == PaymentStatus.PAID && (actualPaymentDate == null || (clause == null && paymentAmountCents == null))) {
            throw new IllegalArgumentException("Paid execution lines require an actual date and amount");
        }
        if (status == PaymentStatus.UNPAID && (actualPaymentDate != null || paymentAmountCents != null)) {
            throw new IllegalArgumentException("Unpaid execution lines cannot carry actual payment facts");
        }
        if (!taxRelationMatches(taxIncludedAmountCents, taxExcludedAmountCents, inputTaxAmountCents)) {
            throw new IllegalArgumentException("Tax-inclusive amount must equal tax-exclusive amount plus input tax");
        }
    }

    public boolean isActive() {
        return active == null || active;
    }

    public ContractExecutionLineCommand(
            UUID id, Long version, int sortOrder, String paymentStatus, String paymentStageCode,
            LocalDate actualPaymentDate, MoneyCents paymentAmountCents, MoneyCents taxIncludedAmountCents,
            MoneyCents taxExcludedAmountCents, MoneyCents inputTaxAmountCents, LocalDate expectedPaymentDate,
            Boolean active) {
        this(id, version, sortOrder, paymentStatus, paymentStageCode, actualPaymentDate, paymentAmountCents,
                taxIncludedAmountCents, taxExcludedAmountCents, inputTaxAmountCents, expectedPaymentDate, active, null);
    }

    private static boolean taxRelationMatches(
            MoneyCents taxIncludedAmountCents,
            MoneyCents taxExcludedAmountCents,
            MoneyCents inputTaxAmountCents) {
        if (taxIncludedAmountCents == null || taxExcludedAmountCents == null || inputTaxAmountCents == null) {
            return true;
        }
        try {
            return taxIncludedAmountCents.value() == Math.addExact(
                    taxExcludedAmountCents.value(), inputTaxAmountCents.value());
        } catch (ArithmeticException exception) {
            return false;
        }
    }

    /** Convenience constructor for domain tests and non-HTTP callers using canonical cent strings. */
    public ContractExecutionLineCommand(
            UUID id,
            Long version,
            int sortOrder,
            String paymentStatus,
            String paymentStageCode,
            LocalDate actualPaymentDate,
            String paymentAmountCents,
            String taxIncludedAmountCents,
            String taxExcludedAmountCents,
            String inputTaxAmountCents,
            LocalDate expectedPaymentDate) {
        this(id, version, sortOrder, paymentStatus, paymentStageCode, actualPaymentDate,
                cents(paymentAmountCents), cents(taxIncludedAmountCents), cents(taxExcludedAmountCents),
                cents(inputTaxAmountCents), expectedPaymentDate, true);
    }

    private static MoneyCents cents(String value) {
        if (value == null) {
            return null;
        }
        if (!CENTS.matcher(value).matches()) {
            throw new IllegalArgumentException("Cent amount must be a nonnegative canonical integer string");
        }
        try {
            return MoneyCents.of(Long.parseLong(value));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Cent amount is outside the long range", exception);
        }
    }
}
