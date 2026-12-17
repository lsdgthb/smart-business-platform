package com.smartbusiness.platform.contract.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.smartbusiness.platform.common.money.MoneyCents;

/**
 * Narrow Task 8 consumption boundary: allocations may read/lock only paid execution facts and
 * must never copy payment status, date, or amount onto a budget table.
 */
public interface PaymentAllocationSource {

    PaidExecutionLine lockPaidExecutionLineForAllocation(int year, UUID executionLineId);

    PaidExecutionLineView findPaidExecutionLineForAllocation(int year, UUID executionLineId);

    List<PaidExecutionLineOption> findPaidExecutionLineOptions(
            int year,
            UUID contractId,
            LocalDate cursorPaymentDate,
            String cursorExecutionLineId,
            int limit);

    record PaidExecutionLine(UUID executionLineId, UUID contractId, int year, LocalDate actualPaymentDate,
                            MoneyCents paymentAmountCents, long version) {
    }

    record PaidExecutionLineView(
            UUID executionLineId,
            UUID contractId,
            int year,
            String contractNumber,
            String contractName,
            LocalDate actualPaymentDate,
            MoneyCents paymentAmountCents,
            long version) {
    }

    record PaidExecutionLineOption(
            UUID executionLineId,
            UUID contractId,
            int year,
            String contractNumber,
            String contractName,
            LocalDate actualPaymentDate,
            MoneyCents paymentAmountCents,
            long version,
            MoneyCents allocatedAmountCents) {
    }
}
