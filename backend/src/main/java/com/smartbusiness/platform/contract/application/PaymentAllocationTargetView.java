package com.smartbusiness.platform.contract.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.smartbusiness.platform.common.money.MoneyCents;

/** Budget DETAIL target and the visible authoritative payments allocated to it. */
public record PaymentAllocationTargetView(
        int budgetFiscalYear,
        UUID budgetContractDetailId,
        UUID budgetProjectId,
        String projectName,
        int contractFiscalYear,
        UUID contractId,
        String contractNumber,
        String contractName,
        String paymentStatusCode,
        LocalDate paymentDate,
        MoneyCents paymentAmountCents,
        MoneyCents receivedAllocatedAmountCents,
        boolean hasHiddenSources,
        List<Item> allocations) {

    public PaymentAllocationTargetView {
        allocations = List.copyOf(allocations);
    }

    public record Item(
            UUID id,
            @JsonSerialize(using = ToStringSerializer.class) long version,
            UUID executionLineId,
            int sourceContractFiscalYear,
            UUID sourceContractId,
            String sourceContractNumber,
            String sourceContractName,
            LocalDate actualPaymentDate,
            MoneyCents sourcePaymentAmountCents,
            MoneyCents sourceAllocatedAmountCents,
            MoneyCents sourceRemainingUnallocatedCents,
            boolean active,
            MoneyCents allocationAmountCents) {
    }
}
