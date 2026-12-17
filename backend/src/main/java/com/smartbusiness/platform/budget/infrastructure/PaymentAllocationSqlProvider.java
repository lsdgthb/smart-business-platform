package com.smartbusiness.platform.budget.infrastructure;

/** Builds allocation candidate SQL only from server-defined clauses and bound values. */
public final class PaymentAllocationSqlProvider {

    public String selectVisibleTargets(PaymentAllocationTargetQueryParameters parameters) {
        StringBuilder sql = new StringBuilder("""
                SELECT d.id, d.budget_fiscal_year, d.budget_project_id, d.contract_fiscal_year,
                       d.contract_id, d.payment_status_code, d.payment_date, d.payment_amount_cents,
                       d.version, p.project_name, p.department_id, p.business_group_id, p.owner_id,
                       c.contract_number_raw, c.name AS contract_name
                FROM budget_contract_detail d
                JOIN budget_project p
                  ON p.id = d.budget_project_id AND p.fiscal_year = d.budget_fiscal_year
                JOIN contract c
                  ON c.id = d.contract_id AND c.fiscal_year = d.contract_fiscal_year
                WHERE d.contract_fiscal_year = #{contractYear} AND d.contract_id = #{contractId}
                  AND d.active = TRUE AND p.active = TRUE AND p.model_version = 'DETAIL'
                  AND d.payment_status_code = 'PAID' AND c.active = TRUE
                  AND (c.contract_status_code IS NULL OR c.contract_status_code <> 'PENDING')
                """);
        appendScope(sql, parameters);
        if (parameters.search() != null) {
            sql.append(" AND (LOCATE(LOWER(#{search}), LOWER(p.project_name)) > 0")
                    .append(" OR LOCATE(LOWER(#{search}), LOWER(c.contract_number_raw)) > 0")
                    .append(" OR LOCATE(LOWER(#{search}), LOWER(c.name)) > 0)");
        }
        if (parameters.cursorProjectName() != null && parameters.cursorDetailId() != null) {
            sql.append(" AND (p.project_name > #{cursorProjectName} OR ")
                    .append("(p.project_name = #{cursorProjectName} AND d.id > #{cursorDetailId}))");
        }
        return sql.append(" ORDER BY p.project_name, d.id LIMIT #{limit}").toString();
    }

    private void appendScope(StringBuilder sql, PaymentAllocationTargetQueryParameters parameters) {
        if (parameters.allScope()) return;
        if (parameters.departmentIds().isEmpty() && parameters.businessGroupIds().isEmpty()
                && parameters.ownerIds().isEmpty()) {
            sql.append(" AND 1 = 0");
            return;
        }
        sql.append(" AND (");
        boolean needOr = false;
        needOr = appendIn(sql, "p.department_id", "departmentIds", parameters.departmentIds().size(), needOr);
        needOr = appendIn(sql, "p.business_group_id", "businessGroupIds", parameters.businessGroupIds().size(), needOr);
        appendIn(sql, "p.owner_id", "ownerIds", parameters.ownerIds().size(), needOr);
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
        sql.append(')');
        return true;
    }
}
