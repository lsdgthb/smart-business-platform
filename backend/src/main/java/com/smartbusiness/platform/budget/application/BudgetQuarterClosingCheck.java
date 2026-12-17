package com.smartbusiness.platform.budget.application;

import java.util.List;
import java.util.Map;

import com.smartbusiness.platform.budget.infrastructure.BudgetMapper;
import com.smartbusiness.platform.year.FiscalYearClosingCheck;
import com.smartbusiness.platform.year.FiscalYearClosingIssue;
import org.springframework.stereotype.Component;

/** Converts persisted quarterly/annual input mismatches into display-safe fiscal close blockers. */
@Component
public class BudgetQuarterClosingCheck implements FiscalYearClosingCheck {

    private final BudgetMapper budgetMapper;

    public BudgetQuarterClosingCheck(BudgetMapper budgetMapper) {
        this.budgetMapper = budgetMapper;
    }

    @Override
    public List<FiscalYearClosingIssue> check(int year) {
        return budgetMapper.selectQuarterMismatches(year).stream()
                .map(this::issue)
                .toList();
    }

    private FiscalYearClosingIssue issue(Map<String, Object> row) {
        return new FiscalYearClosingIssue("BUDGET_QUARTER_TOTAL_MISMATCH",
                "Budget project quarterly total does not match annual expected expenditure.",
                stringValue(row, "id"));
    }

    private String stringValue(Map<String, Object> row, String key) {
        Object value = row.get(key);
        if (value != null || row.containsKey(key)) return value == null ? null : value.toString();
        return row.entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(key))
                .map(Map.Entry::getValue).findFirst().map(Object::toString).orElse(null);
    }
}
