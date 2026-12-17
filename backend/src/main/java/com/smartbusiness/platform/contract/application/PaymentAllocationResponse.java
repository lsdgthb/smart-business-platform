package com.smartbusiness.platform.contract.application;

import java.util.UUID;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.smartbusiness.platform.common.money.MoneyCents;

/** Allocation mutation result. Remaining money is calculated from the locked execution-line fact. */
public record PaymentAllocationResponse(
        UUID id,
        @JsonSerialize(using = ToStringSerializer.class) long version,
        PaymentAllocationTargetModel targetModel,
        UUID monthlyDetailId,
        UUID budgetContractDetailId,
        UUID executionLineId,
        boolean active,
        MoneyCents allocationAmountCents,
        MoneyCents sourcePaymentAmountCents,
        MoneyCents allocatedAmountCents,
        MoneyCents remainingUnallocatedCents) {
}
