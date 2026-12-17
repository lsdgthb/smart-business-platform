package com.smartbusiness.platform.contract.application;

import java.util.UUID;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.smartbusiness.platform.common.money.MoneyCents;

/** One allocation visible to the current user from either side of the relationship. */
public record PaymentAllocationItem(
        UUID id,
        @JsonSerialize(using = ToStringSerializer.class) long version,
        PaymentAllocationTargetModel targetModel,
        UUID monthlyDetailId,
        UUID budgetContractDetailId,
        int budgetFiscalYear,
        UUID targetProjectId,
        String targetProjectName,
        UUID targetContractId,
        String targetContractNumber,
        String targetContractName,
        boolean active,
        MoneyCents allocationAmountCents) {
}
