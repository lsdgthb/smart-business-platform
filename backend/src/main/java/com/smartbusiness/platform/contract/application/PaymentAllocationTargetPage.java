package com.smartbusiness.platform.contract.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.smartbusiness.platform.common.money.MoneyCents;

/** Data-scope filtered DETAIL targets for one authoritative payment source. */
public record PaymentAllocationTargetPage(List<Item> items, Page page) {

    public PaymentAllocationTargetPage {
        items = List.copyOf(items);
    }

    public record Item(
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
            @JsonSerialize(using = ToStringSerializer.class) long version) {
    }

    public record Page(int limit, boolean hasNext, String nextCursor) {
        public Page {
            if (!hasNext) nextCursor = null;
        }
    }
}
