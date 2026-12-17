package com.smartbusiness.platform.contract.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.smartbusiness.platform.common.money.MoneyCents;

/** Authoritative payment facts and the allocation balance calculated from every active allocation. */
public record PaymentAllocationSourceView(
        int contractFiscalYear,
        UUID contractId,
        String contractNumber,
        String contractName,
        UUID executionLineId,
        LocalDate actualPaymentDate,
        MoneyCents sourcePaymentAmountCents,
        @JsonSerialize(using = ToStringSerializer.class) long sourceVersion,
        MoneyCents allocatedAmountCents,
        MoneyCents remainingUnallocatedCents,
        boolean hasHiddenAllocations,
        List<PaymentAllocationItem> allocations) {

    public PaymentAllocationSourceView {
        allocations = List.copyOf(allocations);
    }
}
