package com.smartbusiness.platform.contract.api;

import java.util.ArrayList;
import java.util.List;

import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.contract.application.ContractFilter;
import org.springframework.http.HttpStatus;

/** Limits filter-candidate lookup to a single explicit, server-approved contract field. */
public record ContractFilterValuesRequest(String field, List<ContractSheetQueryRequest.FilterExpression> filters) {

    public ContractFilter.Field toField() {
        try {
            return switch (ContractSheetQueryRequest.required(field)) {
                case "active" -> ContractFilter.Field.ACTIVE;
                case "contractStatusCode" -> ContractFilter.Field.CONTRACT_STATUS;
                case "archiveStatusCode" -> ContractFilter.Field.ARCHIVE_STATUS;
                case "procurementMajorCode" -> ContractFilter.Field.PROCUREMENT_MAJOR;
                case "procurementMinorCode" -> ContractFilter.Field.PROCUREMENT_MINOR;
                case "procurementFiveCode" -> ContractFilter.Field.PROCUREMENT_FIVE;
                case "tb1Code" -> ContractFilter.Field.TB1;
                case "tb2Code" -> ContractFilter.Field.TB2;
                case "tb3Code" -> ContractFilter.Field.TB3;
                default -> throw new IllegalArgumentException("Unsupported contract filter-value field");
            };
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CONTRACT_QUERY_NOT_ALLOWED");
        }
    }

    public List<ContractFilter> toFilters() {
        try {
            List<ContractFilter> normalized = new ArrayList<>();
            for (ContractSheetQueryRequest.FilterExpression expression : filters == null
                    ? List.<ContractSheetQueryRequest.FilterExpression>of() : filters) {
                normalized.add(expression.toFilter(false));
            }
            if (normalized.size() > 19) {
                throw new IllegalArgumentException("Too many filters");
            }
            return List.copyOf(normalized);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CONTRACT_QUERY_NOT_ALLOWED");
        }
    }
}
