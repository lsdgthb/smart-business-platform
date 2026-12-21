package com.smartbusiness.platform.common.api;

import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

/** Counts only editable JSON properties which were actually submitted at the HTTP boundary. */
public final class SubmittedEditableCellCounter {

    private static final Set<String> CONTRACT_PROPERTIES = Set.of(
            "contractNumber", "name", "active", "counterparty", "signedDate", "effectiveStartDate", "expirationDate",
            "totalAmountCents", "payableAmountCents", "archiveStatusCode", "contractStatusCode", "autoRenewCode",
            "exposureCode", "accrualStatusCode", "lastYearAccrualCents", "currentYearAccrualCents",
            "currentYearBudgetCents", "writeOffAmountCents", "procurementMajorCode", "procurementMinorCode",
            "procurementFiveCode", "tb1Code", "tb2Code", "tb3Code", "departmentId", "businessGroupId", "ownerId");
    private static final Set<String> CONTRACT_EXECUTION_LINE_PROPERTIES = Set.of(
            "sortOrder", "paymentStatus", "paymentStageCode", "actualPaymentDate", "paymentAmountCents",
            "taxIncludedAmountCents", "taxExcludedAmountCents", "inputTaxAmountCents", "expectedPaymentDate", "active");
    private static final Set<String> CONTRACT_DETAIL_PROPERTIES = Set.of(
            "vendorGroupName", "projectOwnerName", "handlerName", "signatoryName", "originalCopyCount",
            "exposureAmountCents", "executedExposureAmountCents", "requestDepartmentId", "costDepartmentId", "remarks");
    private static final Set<String> CONTRACT_CLAUSE_PROPERTIES = Set.of(
            "text", "payableAmountCents", "accrualStatus", "accrualDate", "accrualAmountCents", "paymentStatus", "paymentDate");
    private static final Set<String> BUDGET_PROJECT_PROPERTIES = Set.of(
            "projectName", "primaryCategoryCode", "secondaryCategoryCode", "projectStartDate", "expectedAcceptanceDate",
            "annualExpectedExpenditureCents", "quarterOneTotalCents", "quarterTwoTotalCents", "quarterThreeTotalCents",
            "quarterFourTotalCents", "totalCents", "lastYearAccrualCents", "currentYearAccrualCents",
            "currentYearBudgetCents", "writeOffAmountCents", "active", "departmentId", "businessGroupId", "ownerId");
    private static final Set<String> BUDGET_MONTHLY_DETAIL_PROPERTIES = Set.of(
            "monthCode", "contractId", "plannedAmountCents", "active");
    private static final Set<String> BUDGET_DETAIL_PROJECT_PROPERTIES = Set.of(
            "modelVersion", "projectName", "primaryCategoryCode", "secondaryCategoryCode", "itCategoryCode",
            "stockStatusCode", "previousYearExecutedCents",
            "projectAmountCents", "approvalAmountCents", "quarterOneTotalCents", "quarterTwoTotalCents",
            "quarterThreeTotalCents", "quarterFourTotalCents", "budgetAmountDescription",
            "fixedAssetBudgetExcludingTaxCents", "fixedAssetBudgetDescription", "fixedAssetExecutedCents",
            "remarks", "active", "departmentId", "businessGroupId", "businessGroupName", "ownerId", "ownerName",
            "projectContent", "techInvestmentType");
    private static final Set<String> BUDGET_CONTRACT_DETAIL_PROPERTIES = Set.of(
            "contractFiscalYear", "contractId", "paymentStatusCode", "paymentDate", "paymentAmountCents",
            "taxAmountCents", "writeOffAmountCents", "writeOffDate", "executionRemarks", "active");

    private SubmittedEditableCellCounter() {
    }

    public static BatchCount contracts(JsonNode request) {
        BatchCount base = count(request, CONTRACT_PROPERTIES, "executionLines", CONTRACT_EXECUTION_LINE_PROPERTIES);
        if (base.rootCount() == 0) return base;
        long cells = base.editableCellCount();
        for (JsonNode item : request.path("items")) {
            cells += submittedProperties(item.path("details"), CONTRACT_DETAIL_PROPERTIES);
            for (JsonNode line : item.path("executionLines")) {
                cells += submittedProperties(line.path("clause"), CONTRACT_CLAUSE_PROPERTIES);
            }
        }
        return new BatchCount(base.rootCount(), cells);
    }

    public static BatchCount budgetProjects(JsonNode request) {
        return count(request, BUDGET_PROJECT_PROPERTIES, "monthlyDetails", BUDGET_MONTHLY_DETAIL_PROPERTIES);
    }

    public static BatchCount budgetDetailProjects(JsonNode request) {
        return count(request, BUDGET_DETAIL_PROJECT_PROPERTIES, "contractDetails", BUDGET_CONTRACT_DETAIL_PROPERTIES);
    }

    private static BatchCount count(
            JsonNode request,
            Set<String> rootProperties,
            String childrenProperty,
            Set<String> childProperties) {
        JsonNode items = request != null && request.isObject() ? request.get("items") : null;
        if (items == null || !items.isArray()) {
            return new BatchCount(0, 0);
        }
        long cells = 0;
        for (JsonNode item : items) {
            cells += submittedProperties(item, rootProperties);
            JsonNode children = item != null && item.isObject() ? item.get(childrenProperty) : null;
            if (children != null && children.isArray()) {
                for (JsonNode child : children) {
                    cells += submittedProperties(child, childProperties);
                }
            }
        }
        return new BatchCount(items.size(), cells);
    }

    private static int submittedProperties(JsonNode object, Set<String> editableProperties) {
        if (object == null || !object.isObject()) {
            return 0;
        }
        int count = 0;
        for (String property : editableProperties) {
            if (object.has(property)) {
                count++;
            }
        }
        return count;
    }

    public record BatchCount(int rootCount, long editableCellCount) {
    }
}
