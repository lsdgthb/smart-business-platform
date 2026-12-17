package com.smartbusiness.platform.contract.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.contract.application.ContractFilter;
import com.smartbusiness.platform.contract.application.ContractSheetQuery;
import com.smartbusiness.platform.contract.domain.ContractNumber;
import org.springframework.http.HttpStatus;

/** Transport DTO that converts request text into the closed contract query DSL. */
public record ContractSheetQueryRequest(
        String cursor,
        Integer limit,
        List<FilterExpression> filters,
        List<SortExpression> sort) {

    public ContractSheetQuery toQuery() {
        try {
            List<ContractSheetQuery.ContractSort> normalizedSort = new ArrayList<>();
            for (SortExpression expression : sort == null ? List.<SortExpression>of() : sort) {
                normalizedSort.add(expression.toSort());
            }
            return new ContractSheetQuery(cursor, limit == null ? 50 : limit, toFilters(filters), normalizedSort);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CONTRACT_QUERY_NOT_ALLOWED");
        }
    }

    static List<ContractFilter> toFilters(List<FilterExpression> expressions) {
        return toFilters(expressions, false);
    }

    static List<ContractFilter> toFilters(List<FilterExpression> expressions, boolean allowYearFilter) {
        if (expressions == null) return List.of();
        if (expressions.size() > 20) {
            throw new IllegalArgumentException("Too many contract query filters");
        }
        List<ContractFilter> normalized = new ArrayList<>();
        for (FilterExpression expression : expressions) {
            if (expression == null) throw new IllegalArgumentException("Contract query filter is required");
            normalized.add(expression.toFilter(allowYearFilter));
        }
        return normalized;
    }

    public record FilterExpression(String field, String operator, Object value) {
        ContractFilter toFilter(boolean allowYearFilter) {
            ContractFilter.Field normalizedField = switch (required(field)) {
                case "year" -> ContractFilter.Field.YEAR;
                case "contractNumber" -> ContractFilter.Field.CONTRACT_NUMBER;
                case "name" -> ContractFilter.Field.NAME;
                case "active" -> ContractFilter.Field.ACTIVE;
                case "contractStatusCode" -> ContractFilter.Field.CONTRACT_STATUS;
                case "archiveStatusCode" -> ContractFilter.Field.ARCHIVE_STATUS;
                case "expirationDate" -> ContractFilter.Field.EXPIRATION_DATE;
                case "procurementMajorCode" -> ContractFilter.Field.PROCUREMENT_MAJOR;
                case "procurementMinorCode" -> ContractFilter.Field.PROCUREMENT_MINOR;
                case "procurementFiveCode" -> ContractFilter.Field.PROCUREMENT_FIVE;
                case "tb1Code" -> ContractFilter.Field.TB1;
                case "tb2Code" -> ContractFilter.Field.TB2;
                case "tb3Code" -> ContractFilter.Field.TB3;
                default -> throw new IllegalArgumentException("Unsupported contract filter field");
            };
            ContractFilter.Operator normalizedOperator = ContractFilter.Operator.valueOf(required(operator));
            List<String> values = values(value);
            if (normalizedField == ContractFilter.Field.YEAR) {
                boolean validShape = normalizedOperator == ContractFilter.Operator.EQ && value instanceof String
                        || normalizedOperator == ContractFilter.Operator.IN && value instanceof List<?>;
                if (!allowYearFilter || !validShape || values.stream().anyMatch(candidate -> !candidate.matches("[1-9][0-9]{3}"))) {
                    throw new IllegalArgumentException("Year filter requires one year for EQ or a year array for IN");
                }
            }
            if (normalizedField == ContractFilter.Field.CONTRACT_NUMBER && normalizedOperator == ContractFilter.Operator.CONTAINS) {
                values = values.stream().map(ContractNumber::normalize).toList();
            }
            if (normalizedField == ContractFilter.Field.ACTIVE
                    && values.stream().anyMatch(candidate -> !"true".equals(candidate) && !"false".equals(candidate))) {
                throw new IllegalArgumentException("Active filter values must be booleans");
            }
            return new ContractFilter(normalizedField, normalizedOperator, values);
        }
    }

    public record SortExpression(String field, String direction) {
        ContractSheetQuery.ContractSort toSort() {
            ContractSheetQuery.ContractSort.Field normalizedField = switch (required(field)) {
                case "contractNumber" -> ContractSheetQuery.ContractSort.Field.CONTRACT_NUMBER;
                case "name" -> ContractSheetQuery.ContractSort.Field.NAME;
                case "expirationDate" -> ContractSheetQuery.ContractSort.Field.EXPIRATION_DATE;
                case "active" -> ContractSheetQuery.ContractSort.Field.ACTIVE;
                default -> throw new IllegalArgumentException("Unsupported contract sort field");
            };
            return new ContractSheetQuery.ContractSort(normalizedField,
                    ContractSheetQuery.ContractSort.Direction.valueOf(required(direction)));
        }
    }

    static String required(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Value is required");
        }
        return value;
    }

    static List<String> values(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("Filter value is required");
        }
        List<?> source = value instanceof List<?> list ? list : List.of(value);
        if (source.isEmpty() || source.size() > 100) {
            throw new IllegalArgumentException("Filter needs values");
        }
        List<String> normalized = new ArrayList<>();
        for (Object entry : source) {
            if (!(entry instanceof String) && !(entry instanceof Boolean)) {
                throw new IllegalArgumentException("Filter values must be strings or booleans");
            }
            String text = String.valueOf(entry);
            if (text.isBlank() || text.length() > 255) {
                throw new IllegalArgumentException("Filter value is invalid");
            }
            normalized.add(entry instanceof Boolean ? text.toLowerCase(Locale.ROOT) : text);
        }
        return normalized;
    }
}
