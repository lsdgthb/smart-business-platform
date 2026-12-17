package com.smartbusiness.platform.contract.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.smartbusiness.platform.common.money.MoneyCents;

/** Paid execution-line choices for one authorized budget DETAIL target. */
public record PaymentAllocationSourcePage(List<Item> items, Page page) {

    public PaymentAllocationSourcePage {
        items = List.copyOf(items);
    }

    public record Item(
            int contractFiscalYear,
            UUID contractId,
            String contractNumber,
            String contractName,
            UUID executionLineId,
            LocalDate actualPaymentDate,
            MoneyCents sourcePaymentAmountCents,
            @JsonSerialize(using = ToStringSerializer.class) long sourceVersion,
            MoneyCents allocatedAmountCents,
            MoneyCents remainingUnallocatedCents) {
    }

    public record Page(int limit, boolean hasNext, String nextCursor) {
        public Page {
            if (!hasNext) nextCursor = null;
        }
    }
}
