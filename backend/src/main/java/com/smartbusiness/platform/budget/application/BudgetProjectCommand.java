package com.smartbusiness.platform.budget.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.smartbusiness.platform.common.money.MoneyCents;

/** Raw, user-entered budget project values. No financial formula is inferred or persisted by this command. */
public record BudgetProjectCommand(
        UUID id,
        Long version,
        String projectName,
        String primaryCategoryCode,
        String secondaryCategoryCode,
        LocalDate projectStartDate,
        LocalDate expectedAcceptanceDate,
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
        Boolean active,
        UUID departmentId,
        UUID businessGroupId,
        UUID ownerId,
        List<BudgetMonthlyDetailCommand> monthlyDetails) {

    public BudgetProjectCommand {
        if (id == null && version != null) {
            throw new IllegalArgumentException("New budget projects cannot supply a version");
        }
        if (id != null && (version == null || version < 0)) {
            throw new IllegalArgumentException("Existing budget projects require a nonnegative version");
        }
        if (id == null && Boolean.FALSE.equals(active)) {
            throw new IllegalArgumentException("New budget projects must be active");
        }
        if (projectName == null || projectName.isBlank() || primaryCategoryCode == null || primaryCategoryCode.isBlank()
                || annualExpectedExpenditureCents == null) {
            throw new IllegalArgumentException("A budget project needs a name, primary category, and annual expected expenditure");
        }
        monthlyDetails = monthlyDetails == null ? List.of() : List.copyOf(monthlyDetails);
        if (monthlyDetails.size() > 1_000) {
            throw new IllegalArgumentException("A budget project cannot contain more than 1000 monthly details");
        }
    }

    public boolean isActive() {
        return active == null || active;
    }

    public MoneyCents quarterOneTotalOrZero() { return zeroIfNull(quarterOneTotalCents); }
    public MoneyCents quarterTwoTotalOrZero() { return zeroIfNull(quarterTwoTotalCents); }
    public MoneyCents quarterThreeTotalOrZero() { return zeroIfNull(quarterThreeTotalCents); }
    public MoneyCents quarterFourTotalOrZero() { return zeroIfNull(quarterFourTotalCents); }

    private static MoneyCents zeroIfNull(MoneyCents value) {
        return value == null ? MoneyCents.of(0) : value;
    }
}
