package com.smartbusiness.platform.contract.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.smartbusiness.platform.common.concurrency.VersionedEntity;
import com.smartbusiness.platform.common.money.MoneyCents;
import com.smartbusiness.platform.contract.domain.ContractExecutionLine;
import com.smartbusiness.platform.contract.domain.ContractMainDetails;

/** Read model for one contract aggregate in the sheet API. */
public record ContractSheetItem(
        UUID id,
        int year,
        String contractNumber,
        String name,
        boolean active,
        @JsonSerialize(using = ToStringSerializer.class) long version,
        String counterparty,
        LocalDate signedDate,
        LocalDate effectiveStartDate,
        LocalDate expirationDate,
        MoneyCents totalAmountCents,
        MoneyCents payableAmountCents,
        String archiveStatusCode,
        String contractStatusCode,
        String autoRenewCode,
        String exposureCode,
        String accrualStatusCode,
        MoneyCents lastYearAccrualCents,
        MoneyCents currentYearAccrualCents,
        MoneyCents currentYearBudgetCents,
        MoneyCents writeOffAmountCents,
        String procurementMajorCode,
        String procurementMinorCode,
        String procurementFiveCode,
        String tb1Code,
        String tb2Code,
        String tb3Code,
        UUID departmentId,
        UUID businessGroupId,
        UUID ownerId,
        List<ContractExecutionLine> executionLines,
        ContractReferenceCounts referenceCounts,
        String groupSerial,
        ContractMainDetails details,
        ContractLegacyFinancialReview legacyFinancialReview) implements VersionedEntity<UUID> {

    public ContractSheetItem {
        executionLines = List.copyOf(executionLines);
    }
}
