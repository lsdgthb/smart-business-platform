package com.smartbusiness.platform.importexport;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import com.smartbusiness.platform.budget.application.BudgetMonthlyDetailCommand;
import com.smartbusiness.platform.budget.application.BudgetContractDetailCommand;
import com.smartbusiness.platform.budget.application.BudgetDetailProjectCommand;
import com.smartbusiness.platform.budget.application.BudgetModelVersion;
import com.smartbusiness.platform.budget.application.BudgetProjectCommand;
import com.smartbusiness.platform.common.money.MoneyCents;
import com.smartbusiness.platform.contract.application.ContractUpsertCommand;
import org.junit.jupiter.api.Test;

class ImportEditableCellCountTest {

    @Test
    void countsEveryV2EditableFieldAndBudgetMonthlyDetail() {
        ContractUpsertCommand contract = new ContractUpsertCommand(null, null, "CON-1", "合同", true,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, List.of());
        BudgetMonthlyDetailCommand detail = new BudgetMonthlyDetailCommand(null, null, "MONTH_01",
                UUID.randomUUID(), MoneyCents.of(0), true);
        BudgetProjectCommand budget = new BudgetProjectCommand(null, null, "项目", "CAT_1_OPERATIONS", null,
                null, null, MoneyCents.of(0), null, null, null, null, null, null, null, null, null, true,
                null, null, null, List.of(detail));

        assertEquals(27, ImportService.editableCellCount(contract));
        assertEquals(23, ImportService.editableCellCount(budget));
    }

    @Test
    void countsEveryV3EditableFieldAndBudgetContractDetail() {
        BudgetContractDetailCommand detail = new BudgetContractDetailCommand(null, null, 2025, UUID.randomUUID(),
                "PAID", null, MoneyCents.of(100_000), MoneyCents.of(5_000), null, "备注", true);
        BudgetDetailProjectCommand budget = new BudgetDetailProjectCommand(null, null, BudgetModelVersion.DETAIL,
                "项目", "CAT_1_OPERATIONS", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", null, null,
                null, null,
                null, null, null,
                null, null, null, null,
                null, null, null, null, null,
                true, null, null, "数据组", null, "张三", List.of(detail));

        assertEquals(35, ImportService.editableCellCount(budget));
    }
}
