package com.smartbusiness.platform.budget.application;

import java.util.Set;

import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.dictionary.DictionaryItem;
import com.smartbusiness.platform.dictionary.DictionaryResolver;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Validates fixed catalog, date, status, and currently adjudicated detail-model rules. */
@Service
public final class BudgetDetailValidationService {

    private static final String BUDGET_CATEGORY = "BUDGET_CATEGORY";
    private static final Set<String> SECONDARY_OPTIONAL = Set.of(
            "CAT_5_INFRASTRUCTURE_INTEGRATION", "CAT_6_STANDARD_SOFTWARE", "CAT_7_OFFICE_EQUIPMENT");
    private static final Set<String> DETAIL_PAYMENT_STATUSES = Set.of("PAID", "ACCRUED");

    private final DictionaryResolver dictionaryResolver;

    public BudgetDetailValidationService(DictionaryResolver dictionaryResolver) {
        this.dictionaryResolver = dictionaryResolver;
    }

    public void validateProject(int year, BudgetDetailProjectCommand project) {
        DictionaryItem primary = dictionaryResolver.requireActive(
                project.primaryCategoryCode(), BUDGET_CATEGORY, year);
        if (!"EXPENSE_OPERATING".equals(primary.parentCode())
                && !"EXPENSE_CAPITAL".equals(primary.parentCode())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_PRIMARY_CATEGORY_INVALID");
        }
        if (SECONDARY_OPTIONAL.contains(primary.code())) {
            if (project.secondaryCategoryCode() != null) {
                dictionaryResolver.requireActiveChild(
                        project.secondaryCategoryCode(), BUDGET_CATEGORY, primary.code(), year);
            }
        } else if (project.secondaryCategoryCode() == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_CATEGORY_SECONDARY_REQUIRED");
        } else {
            dictionaryResolver.requireActiveChild(
                    project.secondaryCategoryCode(), BUDGET_CATEGORY, primary.code(), year);
        }
        if ("EXPENSE_CAPITAL".equals(primary.parentCode())) {
            if (project.projectStartDate() == null || project.expectedAcceptanceDate() == null) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CAPITAL_PROJECT_DATES_REQUIRED");
            }
            if (project.projectStartDate().isAfter(project.expectedAcceptanceDate())) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CAPITAL_PROJECT_DATE_ORDER_INVALID");
            }
        }
        if (project.itCategoryCode() != null) {
            dictionaryResolver.requireActive(project.itCategoryCode(), "BUDGET_IT_CATEGORY", year);
        }
        if (project.stockStatusCode() != null) {
            dictionaryResolver.requireActive(project.stockStatusCode(), "BUDGET_STOCK_STATUS", year);
        }
        for (BudgetContractDetailCommand detail : project.contractDetails()) {
            dictionaryResolver.requireActive(detail.paymentStatusCode(), "BUDGET_PAYMENT_STATUS", year);
            if (!DETAIL_PAYMENT_STATUSES.contains(detail.paymentStatusCode())) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_DETAIL_PAYMENT_STATUS_INVALID");
            }
        }
    }
}
