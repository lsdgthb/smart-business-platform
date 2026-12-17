package com.smartbusiness.platform.common.money;

import java.math.BigDecimal;

public enum MoneyUnit {
    YUAN(100L, 2),
    WAN(1_000_000L, 6);

    private final long centsPerUnit;
    private final int maximumFractionDigits;

    MoneyUnit(long centsPerUnit, int maximumFractionDigits) {
        this.centsPerUnit = centsPerUnit;
        this.maximumFractionDigits = maximumFractionDigits;
    }

    BigDecimal centsPerUnitAsBigDecimal() {
        return BigDecimal.valueOf(centsPerUnit);
    }

    int maximumFractionDigits() {
        return maximumFractionDigits;
    }
}
