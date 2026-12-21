package com.smartbusiness.platform.contract.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.smartbusiness.platform.common.money.MoneyCents;
import com.smartbusiness.platform.contract.domain.ContractMainDetails;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Complete editable representation of a contract aggregate, excluding server-owned audit fields. */
public record ContractUpsertCommand(
        UUID id,
        Long version,
        @NotBlank @Size(max = 255) String contractNumber,
        @NotBlank @Size(max = 255) String name,
        Boolean active,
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
        String itDomainCategory,
        String techInvestmentType,
        UUID departmentId,
        UUID businessGroupId,
        UUID ownerId,
        @NotNull @Size(max = 1000) List<@Valid ContractExecutionLineCommand> executionLines,
        @Valid ContractMainDetails details) {

    public ContractUpsertCommand(
            UUID id, Long version, String contractNumber, String name, Boolean active, String counterparty,
            LocalDate signedDate, LocalDate effectiveStartDate, LocalDate expirationDate,
            MoneyCents totalAmountCents, MoneyCents payableAmountCents, String archiveStatusCode,
            String contractStatusCode, String autoRenewCode, String exposureCode, String accrualStatusCode,
            MoneyCents lastYearAccrualCents, MoneyCents currentYearAccrualCents, MoneyCents currentYearBudgetCents,
            MoneyCents writeOffAmountCents, String itDomainCategory, String techInvestmentType, UUID departmentId,
            UUID businessGroupId, UUID ownerId, List<ContractExecutionLineCommand> executionLines) {
        this(id, version, contractNumber, name, active, counterparty, signedDate, effectiveStartDate, expirationDate,
                totalAmountCents, payableAmountCents, archiveStatusCode, contractStatusCode, autoRenewCode, exposureCode,
                accrualStatusCode, lastYearAccrualCents, currentYearAccrualCents, currentYearBudgetCents, writeOffAmountCents,
                itDomainCategory, techInvestmentType,
                departmentId, businessGroupId, ownerId, executionLines, null);
    }

    public ContractUpsertCommand {
        if (id == null && version != null) {
            throw new IllegalArgumentException("New contracts cannot supply a version");
        }
        if (id != null && (version == null || version < 0)) {
            throw new IllegalArgumentException("Existing contracts require a nonnegative version");
        }
        if (effectiveStartDate != null && expirationDate != null && effectiveStartDate.isAfter(expirationDate)) {
            throw new IllegalArgumentException("Contract effective dates are invalid");
        }
        itDomainCategory = normalizeBusinessLabel(itDomainCategory, "it domain category");
        techInvestmentType = normalizeBusinessLabel(techInvestmentType, "tech investment type");
        if (executionLines != null) {
            executionLines = List.copyOf(executionLines);
        }
        if (executionLines != null && executionLines.size() > 1_000) {
            throw new IllegalArgumentException("A contract cannot contain more than 1000 execution lines in one request");
        }
    }

    public boolean isActive() {
        return active == null || active;
    }

    private static String normalizeBusinessLabel(String value, String field) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim();
        if (trimmed.length() > 128) {
            throw new IllegalArgumentException("Contract " + field + " cannot exceed 128 characters");
        }
        return trimmed;
    }
}
