package com.smartbusiness.platform.budget.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.money.MoneyCents;
import org.springframework.http.HttpStatus;

/** Exact server-side formulas for the detail budget model. */
public final class BudgetDetailFormula {

    private BudgetDetailFormula() {
    }

    public static FormulaResult calculate(List<BudgetContractDetailCommand> details) {
        long annual = 0;
        Map<UUID, MoneyCents> includedById = new LinkedHashMap<>();
        for (BudgetContractDetailCommand detail : details == null ? List.<BudgetContractDetailCommand>of() : details) {
            if (detail == null) {
                throw new IllegalArgumentException("Budget contract details cannot contain null rows");
            }
            long payment = valueOrZero(detail.paymentAmountCents());
            long writeOff = valueOrZero(detail.writeOffAmountCents());
            if (writeOff > payment) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_WRITE_OFF_RULE_PENDING");
            }
            includedById.put(detail.id(), MoneyCents.of(payment - writeOff));
            if (detail.isActive()) {
                try {
                    annual = Math.addExact(annual, payment);
                } catch (ArithmeticException exception) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_AMOUNT_OUT_OF_RANGE");
                }
            }
        }
        return new FormulaResult(MoneyCents.of(annual), includedById);
    }

    private static long valueOrZero(MoneyCents amount) {
        return amount == null ? 0 : amount.value();
    }

    public record FormulaResult(
            MoneyCents annualExpectedExpenditureCents,
            Map<UUID, MoneyCents> includedByDetailId) {

        public FormulaResult {
            includedByDetailId = Map.copyOf(includedByDetailId);
        }

        public MoneyCents includedFor(UUID detailId) {
            return includedByDetailId.get(detailId);
        }
    }
}
