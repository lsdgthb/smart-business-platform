package com.smartbusiness.platform.contract.application;

import java.util.UUID;

import com.smartbusiness.platform.common.money.MoneyCents;

/** A soft-retirable allocation from one paid execution line to exactly one legacy or DETAIL target. */
public record PaymentAllocationCommand(
        UUID id,
        Long version,
        PaymentAllocationTargetModel targetModel,
        UUID monthlyDetailId,
        UUID budgetContractDetailId,
        UUID executionLineId,
        MoneyCents allocationAmountCents,
        Boolean active) {

    public PaymentAllocationCommand {
        if (targetModel == null && monthlyDetailId != null && budgetContractDetailId == null) {
            targetModel = PaymentAllocationTargetModel.LEGACY_MONTHLY;
        }
        if (id == null && version != null) {
            throw new IllegalArgumentException("New payment allocations cannot supply a version");
        }
        if (id != null && (version == null || version < 0)) {
            throw new IllegalArgumentException("Existing payment allocations require a nonnegative version");
        }
        if (id == null && Boolean.FALSE.equals(active)) {
            throw new IllegalArgumentException("New payment allocations must be active");
        }
        if (targetModel == null || executionLineId == null || allocationAmountCents == null) {
            throw new IllegalArgumentException("A payment allocation needs a target, paid execution line, and amount");
        }
        if (targetModel == PaymentAllocationTargetModel.LEGACY_MONTHLY
                && (monthlyDetailId == null || budgetContractDetailId != null)) {
            throw new IllegalArgumentException("A legacy allocation needs only a monthly detail target");
        }
        if (targetModel == PaymentAllocationTargetModel.CONTRACT_DETAIL
                && (budgetContractDetailId == null || monthlyDetailId != null)) {
            throw new IllegalArgumentException("A detail allocation needs only a budget contract detail target");
        }
    }

    public boolean isActive() {
        return active == null || active;
    }
}
