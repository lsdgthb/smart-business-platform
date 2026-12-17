package com.smartbusiness.platform.budget.application;

import java.util.Comparator;
import java.util.Set;

import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.contract.application.ContractApplicationService;
import com.smartbusiness.platform.dictionary.DictionaryItem;
import com.smartbusiness.platform.dictionary.DictionaryResolver;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Validates only explicit budget rules; financial inputs are never recalculated or overwritten. */
@Service
public class BudgetValidationService {

    private static final String BUDGET_CATEGORY = "BUDGET_CATEGORY";
    private static final String BUDGET_MONTH = "BUDGET_MONTH";
    private static final Set<String> SECONDARY_OPTIONAL = Set.of(
            "CAT_5_INFRASTRUCTURE_INTEGRATION", "CAT_6_STANDARD_SOFTWARE", "CAT_7_OFFICE_EQUIPMENT");

    private final DictionaryResolver dictionaryResolver;
    private final ContractApplicationService contractApplicationService;

    public BudgetValidationService(
            DictionaryResolver dictionaryResolver,
            ContractApplicationService contractApplicationService) {
        this.dictionaryResolver = dictionaryResolver;
        this.contractApplicationService = contractApplicationService;
    }

    public void validateProject(int year, BudgetProjectCommand project) {
        DictionaryItem primary = dictionaryResolver.requireActive(project.primaryCategoryCode(), BUDGET_CATEGORY, year);
        if (!"EXPENSE_OPERATING".equals(primary.parentCode()) && !"EXPENSE_CAPITAL".equals(primary.parentCode())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_PRIMARY_CATEGORY_INVALID");
        }
        if (SECONDARY_OPTIONAL.contains(primary.code())) {
            if (project.secondaryCategoryCode() != null) {
                dictionaryResolver.requireActiveChild(project.secondaryCategoryCode(), BUDGET_CATEGORY, primary.code(), year);
            }
        } else if (project.secondaryCategoryCode() == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_CATEGORY_SECONDARY_REQUIRED");
        } else {
            dictionaryResolver.requireActiveChild(project.secondaryCategoryCode(), BUDGET_CATEGORY, primary.code(), year);
        }
        if ("EXPENSE_CAPITAL".equals(primary.parentCode())) {
            if (project.projectStartDate() == null || project.expectedAcceptanceDate() == null) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CAPITAL_PROJECT_DATES_REQUIRED");
            }
            if (project.projectStartDate().isAfter(project.expectedAcceptanceDate())) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CAPITAL_PROJECT_DATE_ORDER_INVALID");
            }
        }
        for (BudgetMonthlyDetailCommand detail : project.monthlyDetails().stream()
                .sorted(Comparator.comparing((BudgetMonthlyDetailCommand value) -> value.contractId().toString())
                        .thenComparing(BudgetMonthlyDetailCommand::monthCode)
                        .thenComparing(value -> value.id() == null ? "" : value.id().toString()))
                .toList()) {
            validateMonthlyDetail(year, detail);
        }
    }

    public void validateMonthlyDetail(int year, BudgetMonthlyDetailCommand detail) {
        dictionaryResolver.requireActive(detail.monthCode(), BUDGET_MONTH, year);
        contractApplicationService.requireActiveBudgetContract(year, detail.contractId());
    }
}
