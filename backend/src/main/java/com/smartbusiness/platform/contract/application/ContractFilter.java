package com.smartbusiness.platform.contract.application;

import java.util.List;

/** Server-recognized filter only; these enum values are never interpolated from request text as SQL. */
public record ContractFilter(Field field, Operator operator, List<String> values) {

    public enum Field {
        YEAR, CONTRACT_NUMBER, NAME, ACTIVE, CONTRACT_STATUS, ARCHIVE_STATUS, EXPIRATION_DATE,
        PROCUREMENT_MAJOR, PROCUREMENT_MINOR, PROCUREMENT_FIVE, TB1, TB2, TB3
    }

    public enum Operator { EQ, IN, CONTAINS }

    public ContractFilter {
        values = List.copyOf(values);
        if (values.isEmpty() || values.size() > 100) {
            throw new IllegalArgumentException("A contract filter needs between 1 and 100 values");
        }
        if ((operator == Operator.EQ || operator == Operator.CONTAINS) && values.size() != 1) {
            throw new IllegalArgumentException("EQ and CONTAINS contract filters require exactly one value");
        }
        if (operator == Operator.IN) {
            values = values.stream().distinct().sorted().toList();
        }
        if (field == Field.ACTIVE && operator == Operator.CONTAINS) {
            throw new IllegalArgumentException("Boolean contract filters do not support CONTAINS");
        }
        if (field != Field.CONTRACT_NUMBER && field != Field.NAME && operator == Operator.CONTAINS) {
            throw new IllegalArgumentException("Only contract number and name support CONTAINS");
        }
    }
}
