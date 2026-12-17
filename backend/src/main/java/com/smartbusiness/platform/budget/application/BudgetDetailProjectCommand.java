package com.smartbusiness.platform.budget.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.smartbusiness.platform.common.money.MoneyCents;

/** Editable project facts for the month-free detail model; server-owned formulas are absent. */
public record BudgetDetailProjectCommand(
        UUID id,
        Long version,
        BudgetModelVersion modelVersion,
        String projectName,
        String primaryCategoryCode,
        String secondaryCategoryCode,
        String itCategoryCode,
        String stockStatusCode,
        LocalDate projectStartDate,
        LocalDate expectedAcceptanceDate,
        MoneyCents previousYearExecutedCents,
        MoneyCents projectAmountCents,
        MoneyCents approvalAmountCents,
        MoneyCents quarterOneTotalCents,
        MoneyCents quarterTwoTotalCents,
        MoneyCents quarterThreeTotalCents,
        MoneyCents quarterFourTotalCents,
        String budgetAmountDescription,
        MoneyCents fixedAssetBudgetExcludingTaxCents,
        String fixedAssetBudgetDescription,
        MoneyCents fixedAssetExecutedCents,
        String remarks,
        Boolean active,
        UUID departmentId,
        UUID businessGroupId,
        String businessGroupName,
        UUID ownerId,
        String ownerName,
        List<BudgetContractDetailCommand> contractDetails) {

    public BudgetDetailProjectCommand {
        if (id == null && version != null) {
            throw new IllegalArgumentException("New detail-model budget projects cannot supply a version");
        }
        if (id != null && (version == null || version < 0)) {
            throw new IllegalArgumentException("Existing detail-model budget projects require a nonnegative version");
        }
        if (id == null && Boolean.FALSE.equals(active)) {
            throw new IllegalArgumentException("New detail-model budget projects must be active");
        }
        if (modelVersion == null || projectName == null || projectName.isBlank()
                || primaryCategoryCode == null || primaryCategoryCode.isBlank()) {
            throw new IllegalArgumentException("A detail-model budget project needs a model, name, and primary category");
        }
        businessGroupName = normalizeBusinessLabel(businessGroupName, "business group name");
        ownerName = normalizeBusinessLabel(ownerName, "owner name");
        contractDetails = contractDetails == null ? List.of() : List.copyOf(contractDetails);
        if (contractDetails.size() > 1_000) {
            throw new IllegalArgumentException("A budget project cannot contain more than 1000 contract details");
        }
    }

    public boolean isActive() {
        return active == null || active;
    }

    private static String normalizeBusinessLabel(String value, String field) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.trim();
        if (normalized.length() > 160) {
            throw new IllegalArgumentException("Budget " + field + " cannot exceed 160 characters");
        }
        return normalized;
    }
}
