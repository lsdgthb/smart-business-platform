package com.smartbusiness.platform.budget;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.budget.api.BudgetDetailProjectBatchSaveRequest;
import com.smartbusiness.platform.budget.application.BudgetContractDetailCommand;
import com.smartbusiness.platform.budget.application.BudgetDetailFormula;
import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.money.MoneyCents;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BudgetDetailFormulaTest {

    private static final UUID FIRST_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID SECOND_ID = UUID.fromString("10000000-0000-0000-0000-000000000002");
    private static final UUID CONTRACT_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");

    @Test
    void sumsActivePaymentsAndCalculatesEachIncludedAmountInExactCents() {
        var first = detail(FIRST_ID, 10_000_001L, 2_500_001L, true);
        var second = detail(SECOND_ID, 24_500_025L, 5_000_025L, true);

        var result = BudgetDetailFormula.calculate(List.of(first, second));

        assertEquals("34500026", result.annualExpectedExpenditureCents().jsonValue());
        assertEquals("7500000", result.includedFor(FIRST_ID).jsonValue());
        assertEquals("19500000", result.includedFor(SECOND_ID).jsonValue());
    }

    @Test
    void excludesInactiveRowsFromAnnualAndTreatsMissingAmountsAsZero() {
        var blank = new BudgetContractDetailCommand(
                FIRST_ID, 0L, 2025, CONTRACT_ID, "ACCRUED", null,
                null, null, null, null, null, true);
        var inactive = detail(SECOND_ID, 999L, 100L, false);

        var result = BudgetDetailFormula.calculate(List.of(blank, inactive));

        assertEquals("0", result.annualExpectedExpenditureCents().jsonValue());
        assertEquals("0", result.includedFor(FIRST_ID).jsonValue());
        assertEquals("899", result.includedFor(SECOND_ID).jsonValue());
    }

    @Test
    void isolatesTheUnresolvedWriteOffOverPaymentRule() {
        var exception = assertThrows(BusinessException.class, () -> BudgetDetailFormula.calculate(List.of(
                detail(FIRST_ID, 100L, 101L, true))));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, exception.status());
        assertEquals("BUDGET_WRITE_OFF_RULE_PENDING", exception.code());
    }

    @Test
    void rejectsAnnualCentOverflowWithAStableBusinessCode() {
        var exception = assertThrows(BusinessException.class, () -> BudgetDetailFormula.calculate(List.of(
                detail(FIRST_ID, Long.MAX_VALUE, 0L, true),
                detail(SECOND_ID, 1L, 0L, true))));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, exception.status());
        assertEquals("BUDGET_AMOUNT_OUT_OF_RANGE", exception.code());
    }

    @Test
    void strictHttpDtoRejectsProjectAndLineFormulaInputs() {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        var reader = objectMapper.readerFor(BudgetDetailProjectBatchSaveRequest.class)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        String validProject = """
                {
                  "items": [{
                    "modelVersion": "DETAIL",
                    "projectName": "跨年预算",
                    "primaryCategoryCode": "CAT_1_OPERATIONS",
                    "contractDetails": [{
                      "contractFiscalYear": 2025,
                      "contractId": "20000000-0000-0000-0000-000000000001",
                      "paymentStatusCode": "PAID",
                      "paymentAmountCents": "10000"
                    }]
                  }]
                }
                """;

        String projectFormula = validProject.replace(
                "\"projectName\": \"跨年预算\",",
                "\"projectName\": \"跨年预算\", \"annualExpectedExpenditureCents\": \"10000\",");
        String lineFormula = validProject.replace(
                "\"paymentAmountCents\": \"10000\"",
                "\"paymentAmountCents\": \"10000\", \"includedInAnnualBudgetCents\": \"10000\"");

        assertThrows(JsonMappingException.class, () -> reader.readValue(projectFormula));
        assertThrows(JsonMappingException.class, () -> reader.readValue(lineFormula));
    }

    private static BudgetContractDetailCommand detail(UUID id, long payment, long writeOff, boolean active) {
        return new BudgetContractDetailCommand(
                id, 0L, 2025, CONTRACT_ID, "PAID", null,
                MoneyCents.of(payment), null, MoneyCents.of(writeOff), null, null, active);
    }
}
