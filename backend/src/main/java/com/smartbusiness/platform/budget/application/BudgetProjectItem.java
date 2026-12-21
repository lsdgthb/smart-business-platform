package com.smartbusiness.platform.budget.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.smartbusiness.platform.common.money.MoneyCents;

/** A budget aggregate read model with raw finance inputs and allocation-derived payment summary. */
public record BudgetProjectItem(
        UUID id,
        int year,
        BudgetModelVersion modelVersion,
        String projectName,
        String projectContent,
        String techInvestmentType,
        String primaryCategoryCode,
        String secondaryCategoryCode,
        String itCategoryCode,
        String stockStatusCode,
        LocalDate projectStartDate,
        LocalDate expectedAcceptanceDate,
        MoneyCents previousYearExecutedCents,
        MoneyCents projectAmountCents,
        MoneyCents approvalAmountCents,
        MoneyCents annualExpectedExpenditureCents,
        MoneyCents quarterOneTotalCents,
        MoneyCents quarterTwoTotalCents,
        MoneyCents quarterThreeTotalCents,
        MoneyCents quarterFourTotalCents,
        MoneyCents totalCents,
        MoneyCents lastYearAccrualCents,
        MoneyCents currentYearAccrualCents,
        MoneyCents currentYearBudgetCents,
        MoneyCents writeOffAmountCents,
        String budgetAmountDescription,
        MoneyCents fixedAssetBudgetExcludingTaxCents,
        String fixedAssetBudgetDescription,
        MoneyCents fixedAssetExecutedCents,
        String remarks,
        MoneyCents legacyAnnualExpectedExpenditureCents,
        MoneyCents legacyProjectWriteOffCents,
        boolean active,
        @JsonSerialize(using = ToStringSerializer.class) long version,
        UUID departmentId,
        UUID businessGroupId,
        String businessGroupName,
        UUID ownerId,
        String ownerName,
        List<BudgetContractDetailItem> contractDetails,
        List<BudgetMonthlyDetailItem> monthlyDetails,
        List<BudgetMonthlyDetailItem> legacyMonthlyDetails,
        BudgetPaymentSummary actualPaymentSummary) {

    public BudgetProjectItem {
        contractDetails = List.copyOf(contractDetails);
        monthlyDetails = List.copyOf(monthlyDetails);
        legacyMonthlyDetails = List.copyOf(legacyMonthlyDetails);
    }
}
