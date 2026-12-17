package com.smartbusiness.platform.incident.infrastructure;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Parameterized persistence boundary for incident records and their protected associations. */
@Repository
public class BusinessIncidentRepository {

    private static final String INCIDENT_COLUMNS = """
            i.id, i.fiscal_year, i.title, i.occurred_on, i.type_code, i.severity_code, i.status_code,
            i.description, i.impact_description, i.estimated_impact_cents, i.responsible_person,
            i.responsible_department, i.measures_taken, i.follow_up, i.resolution, i.resolved_at,
            i.active, i.department_id, i.business_group_id, i.owner_id, i.version
            """;
    private static final RowMapper<Map<String, Object>> ROW = (resultSet, rowNum) -> {
        Map<String, Object> row = new java.util.LinkedHashMap<>();
        for (int column = 1; column <= resultSet.getMetaData().getColumnCount(); column++) {
            row.put(resultSet.getMetaData().getColumnLabel(column), resultSet.getObject(column));
        }
        return row;
    };

    private final JdbcTemplate jdbcTemplate;

    public BusinessIncidentRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<Map<String, Object>> selectVisible(
            int year, String statusCode, String typeCode, String severityCode, DataScopeContext scope,
            int limit, long offset) {
        StringBuilder sql = new StringBuilder("SELECT ").append(INCIDENT_COLUMNS)
                .append(" FROM business_incident i WHERE i.fiscal_year = ? AND i.active = TRUE");
        List<Object> values = new ArrayList<>(List.of(year));
        appendIncidentFilters(sql, values, statusCode, typeCode, severityCode, scope);
        sql.append(" ORDER BY i.occurred_on DESC, i.updated_at DESC, i.id DESC LIMIT ? OFFSET ?");
        values.add(limit);
        values.add(offset);
        return jdbcTemplate.query(sql.toString(), ROW, values.toArray());
    }

    /** Compatibility read for the separately bounded MCP record adapter. */
    public List<Map<String, Object>> selectVisible(
            int year, String statusCode, String typeCode, String severityCode, DataScopeContext scope) {
        return selectVisible(year, statusCode, typeCode, severityCode, scope, 500, 0);
    }

    public long countVisible(
            int year, String statusCode, String typeCode, String severityCode, DataScopeContext scope) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM business_incident i WHERE i.fiscal_year = ? AND i.active = TRUE");
        List<Object> values = new ArrayList<>(List.of(year));
        appendIncidentFilters(sql, values, statusCode, typeCode, severityCode, scope);
        Long total = jdbcTemplate.queryForObject(sql.toString(), Long.class, values.toArray());
        return total == null ? 0L : total;
    }

    public long countVisibleActiveBudgetProjects(int year, DataScopeContext scope) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM budget_project p WHERE p.fiscal_year = ? AND p.active = TRUE");
        List<Object> values = new ArrayList<>(List.of(year));
        appendScope(sql, values, scope, "p");
        Long total = jdbcTemplate.queryForObject(sql.toString(), Long.class, values.toArray());
        return total == null ? 0L : total;
    }

    public long countVisibleQuarterMismatches(int year, DataScopeContext scope) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM budget_project p WHERE p.fiscal_year = ? AND p.active = TRUE");
        List<Object> values = new ArrayList<>(List.of(year));
        appendQuarterMismatch(sql);
        appendScope(sql, values, scope, "p");
        Long total = jdbcTemplate.queryForObject(sql.toString(), Long.class, values.toArray());
        return total == null ? 0L : total;
    }

    public List<Map<String, Object>> selectVisibleQuarterMismatches(
            int year, DataScopeContext scope, int limit, long offset) {
        StringBuilder sql = new StringBuilder("""
                SELECT p.id, p.project_name, p.annual_expected_expenditure_cents,
                       (CAST(p.quarter_one_total_cents AS DECIMAL(65, 0))
                        + CAST(p.quarter_two_total_cents AS DECIMAL(65, 0))
                        + CAST(p.quarter_three_total_cents AS DECIMAL(65, 0))
                        + CAST(p.quarter_four_total_cents AS DECIMAL(65, 0))) AS quarter_plan_total_cents,
                       ((CAST(p.quarter_one_total_cents AS DECIMAL(65, 0))
                         + CAST(p.quarter_two_total_cents AS DECIMAL(65, 0))
                         + CAST(p.quarter_three_total_cents AS DECIMAL(65, 0))
                         + CAST(p.quarter_four_total_cents AS DECIMAL(65, 0)))
                        - CAST(p.annual_expected_expenditure_cents AS DECIMAL(65, 0))) AS difference_cents
                FROM budget_project p
                WHERE p.fiscal_year = ? AND p.active = TRUE
                """);
        List<Object> values = new ArrayList<>(List.of(year));
        appendQuarterMismatch(sql);
        appendScope(sql, values, scope, "p");
        sql.append(" ORDER BY p.project_name, p.id LIMIT ? OFFSET ?");
        values.add(limit);
        values.add(offset);
        return jdbcTemplate.query(sql.toString(), ROW, values.toArray());
    }

    private void appendQuarterMismatch(StringBuilder sql) {
        sql.append("""
                 AND (CAST(p.quarter_one_total_cents AS DECIMAL(65, 0))
                    + CAST(p.quarter_two_total_cents AS DECIMAL(65, 0))
                    + CAST(p.quarter_three_total_cents AS DECIMAL(65, 0))
                    + CAST(p.quarter_four_total_cents AS DECIMAL(65, 0)))
                    <> CAST(p.annual_expected_expenditure_cents AS DECIMAL(65, 0))
                """);
    }

    private void appendIncidentFilters(
            StringBuilder sql, List<Object> values, String statusCode, String typeCode,
            String severityCode, DataScopeContext scope) {
        if (statusCode != null) { sql.append(" AND i.status_code = ?"); values.add(statusCode); }
        if (typeCode != null) { sql.append(" AND i.type_code = ?"); values.add(typeCode); }
        if (severityCode != null) { sql.append(" AND i.severity_code = ?"); values.add(severityCode); }
        appendScope(sql, values, scope, "i");
    }

    public Map<String, Object> findVisibleById(String id, DataScopeContext scope) {
        StringBuilder sql = new StringBuilder("SELECT ").append(INCIDENT_COLUMNS)
                .append(" FROM business_incident i WHERE i.id = ?");
        List<Object> values = new ArrayList<>(List.of(id));
        appendScope(sql, values, scope, "i");
        return jdbcTemplate.query(sql.toString(), ROW, values.toArray()).stream().findFirst().orElse(null);
    }

    public Map<String, Object> lockById(String id) {
        return jdbcTemplate.query("SELECT " + INCIDENT_COLUMNS + " FROM business_incident i WHERE i.id = ? FOR UPDATE", ROW, id)
                .stream().findFirst().orElse(null);
    }

    public void insert(Map<String, Object> values) {
        jdbcTemplate.update("""
                INSERT INTO business_incident (
                    id, fiscal_year, title, occurred_on, type_code, severity_code, status_code, description,
                    impact_description, estimated_impact_cents, responsible_person, responsible_department,
                    measures_taken, follow_up, resolution, resolved_at, active, department_id, business_group_id,
                    owner_id, version, created_at, created_by, updated_at, updated_by
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0,
                          UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                """, values.get("id"), values.get("year"), values.get("title"), values.get("occurredOn"),
                values.get("typeCode"), values.get("severityCode"), values.get("statusCode"), values.get("description"),
                values.get("impactDescription"), values.get("estimatedImpactCents"), values.get("responsiblePerson"),
                values.get("responsibleDepartment"), values.get("measuresTaken"), values.get("followUp"), values.get("resolution"),
                values.get("resolvedAt"), values.get("active"), values.get("departmentId"), values.get("businessGroupId"),
                values.get("ownerId"), values.get("actorId"), values.get("actorId"));
    }

    public int update(Map<String, Object> values) {
        return jdbcTemplate.update("""
                UPDATE business_incident SET
                    title = ?, occurred_on = ?, type_code = ?, severity_code = ?, status_code = ?, description = ?,
                    impact_description = ?, estimated_impact_cents = ?, responsible_person = ?, responsible_department = ?,
                    measures_taken = ?, follow_up = ?, resolution = ?, resolved_at = ?, active = ?, department_id = ?,
                    business_group_id = ?, owner_id = ?, version = version + 1, updated_at = UTC_TIMESTAMP(6), updated_by = ?
                WHERE id = ? AND fiscal_year = ? AND version = ?
                """, values.get("title"), values.get("occurredOn"), values.get("typeCode"), values.get("severityCode"),
                values.get("statusCode"), values.get("description"), values.get("impactDescription"), values.get("estimatedImpactCents"),
                values.get("responsiblePerson"), values.get("responsibleDepartment"), values.get("measuresTaken"), values.get("followUp"),
                values.get("resolution"), values.get("resolvedAt"), values.get("active"), values.get("departmentId"),
                values.get("businessGroupId"), values.get("ownerId"), values.get("actorId"), values.get("id"), values.get("year"),
                values.get("expectedVersion"));
    }

    /** Keeps one stable relationship row per incident/resource pair; removal only retires that row. */
    public void synchronizeContractAssociations(String incidentId, int year, List<UUID> contractIds, String actorId) {
        List<UUID> orderedIds = canonicalIds(contractIds);
        retireAssociations("incident_contract", "contract_id", incidentId, orderedIds, actorId);
        for (UUID contractId : orderedIds) {
            jdbcTemplate.update("""
                    INSERT INTO incident_contract (
                        incident_id, fiscal_year, contract_id, active, created_at, created_by, updated_at, updated_by, retired_at, retired_by
                    ) VALUES (?, ?, ?, TRUE, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?, NULL, NULL)
                    ON DUPLICATE KEY UPDATE active = TRUE, updated_at = UTC_TIMESTAMP(6), updated_by = ?,
                        retired_at = NULL, retired_by = NULL
                    """, incidentId, year, contractId.toString(), actorId, actorId, actorId);
        }
    }

    /** Keeps one stable relationship row per incident/resource pair; removal only retires that row. */
    public void synchronizeBudgetProjectAssociations(String incidentId, int year, List<UUID> budgetProjectIds, String actorId) {
        List<UUID> orderedIds = canonicalIds(budgetProjectIds);
        retireAssociations("incident_budget_project", "budget_project_id", incidentId, orderedIds, actorId);
        for (UUID projectId : orderedIds) {
            jdbcTemplate.update("""
                    INSERT INTO incident_budget_project (
                        incident_id, fiscal_year, budget_project_id, active, created_at, created_by, updated_at, updated_by, retired_at, retired_by
                    ) VALUES (?, ?, ?, TRUE, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?, NULL, NULL)
                    ON DUPLICATE KEY UPDATE active = TRUE, updated_at = UTC_TIMESTAMP(6), updated_by = ?,
                        retired_at = NULL, retired_by = NULL
                    """, incidentId, year, projectId.toString(), actorId, actorId, actorId);
        }
    }

    public List<Map<String, Object>> selectContractsByIncidentIds(List<String> incidentIds) {
        if (incidentIds.isEmpty()) return List.of();
        return jdbcTemplate.query("""
                SELECT ic.incident_id, c.id, c.contract_number_raw, c.name, c.department_id, c.business_group_id, c.owner_id
                FROM incident_contract ic JOIN contract c ON c.id = ic.contract_id AND c.fiscal_year = ic.fiscal_year
                WHERE ic.active = TRUE AND ic.incident_id IN (%s) ORDER BY c.contract_number_normalized, c.id
                """.formatted(placeholders(incidentIds.size())), ROW, incidentIds.toArray());
    }

    public List<Map<String, Object>> selectBudgetProjectsByIncidentIds(List<String> incidentIds) {
        if (incidentIds.isEmpty()) return List.of();
        return jdbcTemplate.query("""
                SELECT ibp.incident_id, p.id, p.project_name, p.department_id, p.business_group_id, p.owner_id
                FROM incident_budget_project ibp JOIN budget_project p ON p.id = ibp.budget_project_id AND p.fiscal_year = ibp.fiscal_year
                WHERE ibp.active = TRUE AND ibp.incident_id IN (%s) ORDER BY p.project_name, p.id
                """.formatted(placeholders(incidentIds.size())), ROW, incidentIds.toArray());
    }

    public Map<String, Object> lockActiveContract(int year, UUID contractId) {
        return jdbcTemplate.query("""
                SELECT c.id, c.fiscal_year, c.department_id, c.business_group_id, c.owner_id
                FROM contract c WHERE c.fiscal_year = ? AND c.id = ? AND c.active = TRUE FOR UPDATE
                """, ROW, year, contractId.toString()).stream().findFirst().orElse(null);
    }

    public Map<String, Object> lockActiveBudgetProject(int year, UUID projectId) {
        return jdbcTemplate.query("""
                SELECT p.id, p.fiscal_year, p.department_id, p.business_group_id, p.owner_id
                FROM budget_project p WHERE p.fiscal_year = ? AND p.id = ? AND p.active = TRUE FOR UPDATE
                """, ROW, year, projectId.toString()).stream().findFirst().orElse(null);
    }

    public List<Map<String, Object>> selectActiveContractOptions(int year, DataScopeContext scope) {
        StringBuilder sql = new StringBuilder("""
                SELECT c.id, c.contract_number_raw, c.name, c.version
                FROM contract c WHERE c.fiscal_year = ? AND c.active = TRUE
                """);
        List<Object> values = new ArrayList<>(List.of(year));
        appendScope(sql, values, scope, "c");
        sql.append(" ORDER BY c.contract_number_normalized, c.id LIMIT 500");
        return jdbcTemplate.query(sql.toString(), ROW, values.toArray());
    }

    public List<Map<String, Object>> selectActiveBudgetProjectOptions(int year, DataScopeContext scope) {
        StringBuilder sql = new StringBuilder("""
                SELECT p.id, p.project_name, p.version
                FROM budget_project p WHERE p.fiscal_year = ? AND p.active = TRUE
                """);
        List<Object> values = new ArrayList<>(List.of(year));
        appendScope(sql, values, scope, "p");
        sql.append(" ORDER BY p.project_name, p.id LIMIT 500");
        return jdbcTemplate.query(sql.toString(), ROW, values.toArray());
    }

    private void retireAssociations(String table, String resourceColumn, String incidentId, List<UUID> retainedIds, String actorId) {
        StringBuilder sql = new StringBuilder("UPDATE ").append(table)
                .append(" SET active = FALSE, retired_at = UTC_TIMESTAMP(6), retired_by = ?, ")
                .append("updated_at = UTC_TIMESTAMP(6), updated_by = ? WHERE incident_id = ? AND active = TRUE");
        List<Object> values = new ArrayList<>(List.of(actorId, actorId, incidentId));
        if (!retainedIds.isEmpty()) {
            sql.append(" AND ").append(resourceColumn).append(" NOT IN (")
                    .append(placeholders(retainedIds.size())).append(')');
            retainedIds.forEach(id -> values.add(id.toString()));
        }
        jdbcTemplate.update(sql.toString(), values.toArray());
    }

    private static List<UUID> canonicalIds(List<UUID> ids) {
        return ids.stream().distinct().sorted(Comparator.comparing(UUID::toString)).toList();
    }

    private void appendScope(StringBuilder sql, List<Object> values, DataScopeContext scope, String alias) {
        if (scope.isAll()) return;
        List<UUID> departments = List.copyOf(scope.departmentIds());
        List<UUID> groups = List.copyOf(scope.businessGroupIds());
        List<UUID> owners = List.copyOf(scope.ownerIds());
        if (departments.isEmpty() && groups.isEmpty() && owners.isEmpty()) { sql.append(" AND 1 = 0"); return; }
        sql.append(" AND (");
        boolean or = false;
        or = appendScopePart(sql, values, alias + ".department_id", departments, or);
        or = appendScopePart(sql, values, alias + ".business_group_id", groups, or);
        appendScopePart(sql, values, alias + ".owner_id", owners, or);
        sql.append(')');
    }

    private boolean appendScopePart(StringBuilder sql, List<Object> values, String column, List<UUID> ids, boolean or) {
        if (ids.isEmpty()) return or;
        if (or) sql.append(" OR ");
        sql.append(column).append(" IN (").append(placeholders(ids.size())).append(')');
        ids.forEach(id -> values.add(id.toString()));
        return true;
    }

    private static String placeholders(int count) { return String.join(", ", java.util.Collections.nCopies(count, "?")); }
}
