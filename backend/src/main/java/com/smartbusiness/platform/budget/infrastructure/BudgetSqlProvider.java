package com.smartbusiness.platform.budget.infrastructure;

/** Builds budget list SQL only from server-defined clauses and bound values. */
public final class BudgetSqlProvider {

    public String selectVisibleProjects(BudgetQueryParameters parameters) {
        StringBuilder sql = new StringBuilder("SELECT ").append(BudgetMapper.PROJECT_COLUMNS)
                .append(" FROM budget_project p WHERE p.fiscal_year = #{year}");
        appendScope(sql, parameters);
        if (parameters.cursorProjectName() != null && parameters.cursorId() != null) {
            sql.append(" AND (p.project_name > #{cursorProjectName} OR ")
                    .append("(p.project_name = #{cursorProjectName} AND p.id > #{cursorId}))");
        }
        sql.append(" ORDER BY p.project_name ASC, p.id ASC LIMIT #{limit}");
        return sql.toString();
    }

    private void appendScope(StringBuilder sql, BudgetQueryParameters parameters) {
        if (parameters.allScope()) return;
        if (parameters.departmentIds().isEmpty() && parameters.businessGroupIds().isEmpty() && parameters.ownerIds().isEmpty()) {
            sql.append(" AND 1 = 0");
            return;
        }
        sql.append(" AND (");
        boolean appended = false;
        appended = appendIn(sql, "p.department_id", "departmentIds", parameters.departmentIds().size(), appended);
        appended = appendIn(sql, "p.business_group_id", "businessGroupIds", parameters.businessGroupIds().size(), appended);
        appendIn(sql, "p.owner_id", "ownerIds", parameters.ownerIds().size(), appended);
        sql.append(')');
    }

    private boolean appendIn(StringBuilder sql, String column, String property, int size, boolean appended) {
        if (size == 0) return appended;
        if (appended) sql.append(" OR ");
        sql.append(column).append(" IN (");
        for (int index = 0; index < size; index++) {
            if (index > 0) sql.append(", ");
            sql.append("#{").append(property).append('[').append(index).append("]}");
        }
        sql.append(')');
        return true;
    }
}
