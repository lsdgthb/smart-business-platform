package com.smartbusiness.platform.contract.application;

import com.smartbusiness.platform.common.money.MoneyCents;

/** Values with a known aggregate source and no reliable individual-clause allocation. */
public record ContractLegacyFinancialReview(
        Source source,
        Status status,
        MoneyCents payableAmountCents,
        String accrualStatusCode,
        MoneyCents lastYearAccrualCents,
        MoneyCents currentYearAccrualCents) {

    public enum Source { CONTRACT_ROOT }
    public enum Status { NEEDS_REVIEW }
}
