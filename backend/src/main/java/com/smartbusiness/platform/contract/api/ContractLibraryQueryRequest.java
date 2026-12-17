package com.smartbusiness.platform.contract.api;

import java.util.List;

import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.contract.application.ContractLibraryQuery;
import com.smartbusiness.platform.contract.application.ContractSheetQuery;
import com.smartbusiness.platform.contract.application.ContractSheetQuery.ContractSort;
import org.springframework.http.HttpStatus;

public record ContractLibraryQueryRequest(
        Integer year,
        String search,
        String cursor,
        Integer limit,
        List<ContractSheetQueryRequest.FilterExpression> filters,
        List<ContractSheetQueryRequest.SortExpression> sort) {

    public ContractLibraryQuery toQuery() {
        try {
            ContractSheetQuery sheetQuery = new ContractSheetQuery(cursor, limit == null ? 50 : limit,
                    ContractSheetQueryRequest.toFilters(filters, true), toLibrarySort());
            return new ContractLibraryQuery(year, search, sheetQuery);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CONTRACT_QUERY_NOT_ALLOWED");
        }
    }

    private List<ContractSort> toLibrarySort() {
        if (sort == null || sort.isEmpty()) return List.of();
        if (sort.size() > 1 || sort.getFirst() == null) {
            throw new IllegalArgumentException("Contract query accepts at most one sort");
        }
        ContractSheetQueryRequest.SortExpression expression = sort.getFirst();
        ContractSort.Field field = switch (ContractSheetQueryRequest.required(expression.field())) {
            case "groupSerial" -> ContractSort.Field.GROUP_SERIAL;
            case "year" -> ContractSort.Field.YEAR;
            default -> null;
        };
        return List.of(field == null ? expression.toSort() : new ContractSort(field,
                ContractSort.Direction.valueOf(ContractSheetQueryRequest.required(expression.direction()))));
    }
}
