package com.smartbusiness.platform.contract.infrastructure;

import java.util.List;

import com.smartbusiness.platform.contract.application.ContractFilter;
import com.smartbusiness.platform.contract.application.ContractSheetQuery;

/** Builds only SQL fragments selected by server enums; values are always MyBatis bindings. */
public final class ContractSqlProvider {

    public String selectContracts(ContractQueryParameters parameters) {
        StringBuilder sql = baseVisibleContracts(parameters);
        ContractSheetQuery.ContractSort sort = sort(parameters.sort());
        String sortExpression = sortExpression(sort.field());
        if (parameters.cursorSortValue() != null && parameters.cursorId() != null) {
            String comparison = sort.direction() == ContractSheetQuery.ContractSort.Direction.ASC ? ">" : "<";
            sql.append(" AND (").append(sortExpression).append(' ').append(comparison).append(" #{cursorSortValue}")
                    .append(" OR (").append(sortExpression).append(" = #{cursorSortValue} AND c.id ")
                    .append(comparison).append(" #{cursorId}))");
        }
        sql.append(" ORDER BY ").append(sortExpression).append(' ').append(sort.direction().name())
                .append(", c.id ").append(sort.direction().name()).append(" LIMIT #{limit}");
        return sql.toString();
    }

    public String selectFilterValues(ContractFilterValuesParameters parameters) {
        StringBuilder sql = baseVisibleContracts(parameters.query());
        sql.append(" AND ").append(filterColumn(parameters.field())).append(" IS NOT NULL")
                .append(" GROUP BY ").append(filterColumn(parameters.field()))
                .append(" ORDER BY ").append(filterColumn(parameters.field())).append(" LIMIT 500");
        return "SELECT " + filterColumn(parameters.field()) + " AS value" + sql.substring(sql.indexOf(" FROM "));
    }

    public String selectVisibleBudgetContractDisplays(ContractDisplayQueryParameters parameters) {
        StringBuilder sql = new StringBuilder(
                "SELECT c.fiscal_year, c.id, c.contract_number_raw, c.name FROM contract c WHERE ");
        if (parameters.keys().isEmpty()) {
            return sql.append("1 = 0").toString();
        }
        sql.append('(');
        for (int index = 0; index < parameters.keys().size(); index++) {
            if (index > 0) sql.append(" OR ");
            sql.append("(c.fiscal_year = #{keys[").append(index).append("].fiscalYear}")
                    .append(" AND c.id = #{keys[").append(index).append("].contractId})");
        }
        sql.append(')');
        appendDisplayScope(sql, parameters);
        sql.append(" ORDER BY c.fiscal_year, c.id");
        return sql.toString();
    }

    private StringBuilder baseVisibleContracts(ContractQueryParameters parameters) {
        StringBuilder sql = new StringBuilder("SELECT ").append(ContractMapper.CONTRACT_COLUMNS)
                .append(" FROM contract c WHERE 1 = 1");
        if (parameters.year() != null) sql.append(" AND c.fiscal_year = #{year}");
        appendScope(sql, parameters);
        appendFilters(sql, parameters.filters());
        if (parameters.searchName() != null) {
            sql.append(" AND (LOCATE(LOWER(#{searchName}), LOWER(c.name)) > 0");
            if (parameters.searchNumber() != null) {
                sql.append(" OR LOCATE(#{searchNumber}, c.contract_number_normalized) > 0");
            }
            sql.append(')');
        }
        if (parameters.excludePending()) {
            sql.append(" AND (c.contract_status_code IS NULL OR c.contract_status_code <> 'PENDING')");
        }
        return sql;
    }

    private void appendScope(StringBuilder sql, ContractQueryParameters parameters) {
        if (parameters.allScope()) return;
        if (parameters.departmentIds().isEmpty() && parameters.businessGroupIds().isEmpty() && parameters.ownerIds().isEmpty()) {
            sql.append(" AND 1 = 0");
            return;
        }
        sql.append(" AND (");
        boolean needOr = false;
        needOr = appendIn(sql, "c.department_id", "departmentIds", parameters.departmentIds().size(), needOr);
        needOr = appendIn(sql, "c.business_group_id", "businessGroupIds", parameters.businessGroupIds().size(), needOr);
        appendIn(sql, "c.owner_id", "ownerIds", parameters.ownerIds().size(), needOr);
        sql.append(')');
    }

    private void appendDisplayScope(StringBuilder sql, ContractDisplayQueryParameters parameters) {
        if (parameters.allScope()) return;
        if (parameters.departmentIds().isEmpty() && parameters.businessGroupIds().isEmpty()
                && parameters.ownerIds().isEmpty()) {
            sql.append(" AND 1 = 0");
            return;
        }
        sql.append(" AND (");
        boolean needOr = false;
        needOr = appendIn(sql, "c.department_id", "departmentIds", parameters.departmentIds().size(), needOr);
        needOr = appendIn(sql, "c.business_group_id", "businessGroupIds", parameters.businessGroupIds().size(), needOr);
        appendIn(sql, "c.owner_id", "ownerIds", parameters.ownerIds().size(), needOr);
        sql.append(')');
    }

    private boolean appendIn(StringBuilder sql, String column, String property, int size, boolean needOr) {
        if (size == 0) return needOr;
        if (needOr) sql.append(" OR ");
        sql.append(column).append(" IN (");
        for (int index = 0; index < size; index++) {
            if (index > 0) sql.append(", ");
            sql.append("#{").append(property).append('[').append(index).append("]}");
        }
        return sql.append(')').length() > 0;
    }

    private void appendFilters(StringBuilder sql, List<ContractFilter> filters) {
        for (int filterIndex = 0; filterIndex < filters.size(); filterIndex++) {
            ContractFilter filter = filters.get(filterIndex);
            String column = filterColumn(filter.field());
            switch (filter.operator()) {
                case EQ -> sql.append(" AND ").append(column).append(" = #{filters[").append(filterIndex).append("].values[0]}");
                case CONTAINS -> sql.append(" AND LOCATE(LOWER(#{filters[").append(filterIndex)
                        .append("].values[0]}), LOWER(").append(column).append(")) > 0");
                case IN -> {
                    sql.append(" AND ").append(column).append(" IN (");
                    for (int valueIndex = 0; valueIndex < filter.values().size(); valueIndex++) {
                        if (valueIndex > 0) sql.append(", ");
                        sql.append("#{filters[").append(filterIndex).append("].values[").append(valueIndex).append("]}");
                    }
                    sql.append(')');
                }
            }
        }
    }

    private ContractSheetQuery.ContractSort sort(ContractSheetQuery.ContractSort requested) {
        return requested == null ? new ContractSheetQuery.ContractSort(
                ContractSheetQuery.ContractSort.Field.CONTRACT_NUMBER, ContractSheetQuery.ContractSort.Direction.ASC) : requested;
    }

    private String sortExpression(ContractSheetQuery.ContractSort.Field field) {
        return switch (field) {
            case GROUP_SERIAL -> "c.group_serial";
            case YEAR -> "c.fiscal_year";
            case CONTRACT_NUMBER -> "c.contract_number_normalized";
            case NAME -> "c.name";
            case EXPIRATION_DATE -> "COALESCE(DATE_FORMAT(c.expiration_date, '%Y-%m-%d'), '')";
            case ACTIVE -> "IF(c.active, 'true', 'false')";
        };
    }

    private String filterColumn(ContractFilter.Field field) {
        return switch (field) {
            case YEAR -> "c.fiscal_year";
            case CONTRACT_NUMBER -> "c.contract_number_normalized";
            case NAME -> "c.name";
            case ACTIVE -> "IF(c.active, 'true', 'false')";
            case CONTRACT_STATUS -> "c.contract_status_code";
            case ARCHIVE_STATUS -> "c.archive_status_code";
            case EXPIRATION_DATE -> "DATE_FORMAT(c.expiration_date, '%Y-%m-%d')";
            case PROCUREMENT_MAJOR -> "c.procurement_major_code";
            case PROCUREMENT_MINOR -> "c.procurement_minor_code";
            case PROCUREMENT_FIVE -> "c.procurement_five_code";
            case TB1 -> "c.tb1_code";
            case TB2 -> "c.tb2_code";
            case TB3 -> "c.tb3_code";
        };
    }
}
