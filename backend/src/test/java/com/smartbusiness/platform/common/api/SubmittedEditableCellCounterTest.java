package com.smartbusiness.platform.common.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SubmittedEditableCellCounterTest {

    @Test
    void countsOnlySubmittedEditableFieldsInTheDetailBudgetContract() throws Exception {
        var request = new ObjectMapper().readTree("""
                {
                  "items": [{
                    "id": "10000000-0000-0000-0000-000000000001",
                    "version": "7",
                    "modelVersion": "DETAIL",
                    "projectName": "项目",
                    "primaryCategoryCode": "CAT_4_SYSTEM_CONSTRUCTION",
                    "secondaryCategoryCode": "CAT_4_1_DEVELOPMENT_TESTING_EXISTING",
                    "itCategoryCode": "IT_GOVERNANCE",
                    "stockStatusCode": "STOCK_EXISTING",
                    "projectStartDate": "2026-01-01",
                    "expectedAcceptanceDate": "2026-12-31",
                    "previousYearExecutedCents": "1",
                    "projectAmountCents": "2",
                    "approvalAmountCents": "3",
                    "quarterOneTotalCents": "4",
                    "quarterTwoTotalCents": "5",
                    "quarterThreeTotalCents": "6",
                    "quarterFourTotalCents": "7",
                    "budgetAmountDescription": "说明",
                    "fixedAssetBudgetExcludingTaxCents": "8",
                    "fixedAssetBudgetDescription": "固资说明",
                    "fixedAssetExecutedCents": "9",
                    "remarks": "备注",
                    "active": true,
                    "departmentId": null,
                    "businessGroupId": null,
                    "ownerId": null,
                    "annualExpectedExpenditureCents": "999",
                    "monthlyDetails": [{"monthCode": "MONTH_01"}],
                    "contractDetails": [{
                      "id": "20000000-0000-0000-0000-000000000001",
                      "version": "2",
                      "contractFiscalYear": 2025,
                      "contractId": "30000000-0000-0000-0000-000000000001",
                      "paymentStatusCode": "PAID",
                      "paymentDate": "2026-02-01",
                      "paymentAmountCents": "10",
                      "writeOffAmountCents": "1",
                      "writeOffDate": "2026-02-02",
                      "executionRemarks": "执行备注",
                      "active": true,
                      "includedInAnnualBudgetCents": "9",
                      "contractName": "展示字段"
                    }]
                  }]
                }
                """);

        SubmittedEditableCellCounter.BatchCount count =
                SubmittedEditableCellCounter.budgetDetailProjects(request);

        assertEquals(1, count.rootCount());
        assertEquals(33, count.editableCellCount());
    }
}
