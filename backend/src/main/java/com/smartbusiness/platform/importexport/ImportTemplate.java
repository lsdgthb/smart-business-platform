package com.smartbusiness.platform.importexport;

import java.util.List;

/** Immutable, versioned import wire format. Values are intentionally string cells until domain validation. */
public record ImportTemplate(Module module, String version, String unit, List<String> columns) {
    public static final String MARKER = "SMART_BUSINESS_IMPORT";

    public ImportTemplate {
        columns = List.copyOf(columns);
    }

    /** Legacy month-based, ten-thousand-yuan budget wire format. Never change its columns. */
    public static ImportTemplate budgetV2() {
        return new ImportTemplate(Module.BUDGET, "2", "万元", List.of(
                "projectName", "primaryCategoryCode", "secondaryCategoryCode", "projectStartDate", "expectedAcceptanceDate",
                "annualExpectedExpenditure", "quarterOneTotal", "quarterTwoTotal", "quarterThreeTotal", "quarterFourTotal",
                "total", "lastYearAccrual", "currentYearAccrual", "currentYearBudget", "writeOffAmount", "active",
                "contractId", "monthCode", "plannedAmount", "monthlyDetailSourceId", "monthlyDetailSourceVersion", "monthlyDetailActive",
                "departmentId", "businessGroupId", "ownerId", "sourceId", "sourceVersion"));
    }

    /** Current month-free budget wire format. Formula and historical snapshot fields are intentionally absent. */
    public static ImportTemplate budgetV3() {
        return new ImportTemplate(Module.BUDGET, "3", "元", List.of(
                "modelVersion", "projectName", "primaryCategoryCode", "secondaryCategoryCode", "itCategoryCode",
                "stockStatusCode", "projectStartDate", "expectedAcceptanceDate", "previousYearExecuted", "projectAmount",
                "approvalAmount", "quarterOneTotal", "quarterTwoTotal", "quarterThreeTotal", "quarterFourTotal",
                "budgetAmountDescription", "fixedAssetBudgetExcludingTax", "fixedAssetBudgetDescription",
                "fixedAssetExecuted", "remarks", "active", "contractFiscalYear", "contractId", "paymentStatusCode",
                "paymentDate", "paymentAmount", "writeOffAmount", "writeOffDate", "executionRemarks",
                "contractDetailSourceId", "contractDetailSourceVersion", "contractDetailActive", "departmentId",
                "businessGroupId", "businessGroupName", "ownerId", "ownerName", "sourceId", "sourceVersion"));
    }

    /** Previously issued V3 header. It remains readable, but new exports use {@link #budgetV3()}. */
    public static ImportTemplate budgetV3Legacy() {
        return new ImportTemplate(Module.BUDGET, "3", "元", List.of(
                "modelVersion", "projectName", "primaryCategoryCode", "secondaryCategoryCode", "itCategoryCode",
                "stockStatusCode", "projectStartDate", "expectedAcceptanceDate", "previousYearExecuted", "projectAmount",
                "approvalAmount", "quarterOneTotal", "quarterTwoTotal", "quarterThreeTotal", "quarterFourTotal",
                "budgetAmountDescription", "fixedAssetBudgetExcludingTax", "fixedAssetBudgetDescription",
                "fixedAssetExecuted", "remarks", "active", "contractFiscalYear", "contractId", "paymentStatusCode",
                "paymentDate", "paymentAmount", "writeOffAmount", "writeOffDate", "executionRemarks",
                "contractDetailSourceId", "contractDetailSourceVersion", "contractDetailActive", "departmentId",
                "businessGroupId", "ownerId", "sourceId", "sourceVersion"));
    }

    /** Current budget template alias retained for callers that do not select an explicit version. */
    public static ImportTemplate budget() {
        return budgetV3();
    }

    /** Historical root-only contract wire format. Never change its columns. */
    public static ImportTemplate contractV2() {
        return new ImportTemplate(Module.CONTRACT, "2", "元", List.of(
                "contractNumber", "name", "active", "counterparty", "signedDate", "effectiveStartDate", "expirationDate",
                "totalAmount", "payableAmount", "archiveStatusCode", "contractStatusCode", "autoRenewCode",
                "exposureCode", "accrualStatusCode", "lastYearAccrual", "currentYearAccrual", "currentYearBudget",
                "writeOffAmount", "procurementMajorCode", "procurementMinorCode", "procurementFiveCode", "tb1Code",
                "tb2Code", "tb3Code", "departmentId", "businessGroupId", "ownerId", "sourceId", "sourceVersion"));
    }

    /** Current clause-ledger contract wire format. One active payment clause occupies one row. */
    public static ImportTemplate contractV3() {
        return new ImportTemplate(Module.CONTRACT, "3", "元", List.of(
                "contractNumber", "name", "active", "counterparty", "signedDate", "effectiveStartDate", "expirationDate",
                "totalAmount", "archiveStatusCode", "contractStatusCode", "autoRenewCode", "exposureCode",
                "procurementMajorCode", "procurementMinorCode", "procurementFiveCode", "tb1Code", "tb2Code", "tb3Code",
                "departmentId", "businessGroupId", "ownerId", "vendorGroupName", "projectOwnerName", "handlerName",
                "signatoryName", "originalCopyCount", "exposureAmount", "executedExposureAmount", "requestDepartmentId",
                "costDepartmentId", "remarks", "executionLineSortOrder", "clauseText", "clausePayableAmount",
                "clauseAccrualStatus", "clauseAccrualDate", "clauseAccrualAmount", "clausePaymentStatus",
                "clausePaymentDate", "taxIncludedAmount", "taxExcludedAmount", "executionLineActive",
                "executionLineSourceId", "executionLineSourceVersion", "sourceId", "sourceVersion"));
    }

    /** Current contract template alias retained for callers that do not select an explicit version. */
    public static ImportTemplate contract() {
        return contractV3();
    }

    public static ImportTemplate forModule(Module module) {
        return module == Module.BUDGET ? budget() : contract();
    }

    public static ImportTemplate forModuleAndVersion(Module module, String version) {
        if (module == Module.BUDGET && "2".equals(version)) return budgetV2();
        if (module == Module.BUDGET && "3".equals(version)) return budgetV3();
        if (module == Module.CONTRACT && "2".equals(version)) return contractV2();
        if (module == Module.CONTRACT && "3".equals(version)) return contractV3();
        throw new IllegalArgumentException("Unsupported import template version");
    }

    public static ImportTemplate forDownload(Module module, Integer version) {
        String selected = version == null ? "3" : version.toString();
        return forModuleAndVersion(module, selected);
    }

    public enum Module { BUDGET, CONTRACT }
}
