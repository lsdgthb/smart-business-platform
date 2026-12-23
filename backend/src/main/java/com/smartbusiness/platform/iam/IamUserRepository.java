package com.smartbusiness.platform.iam;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** JDBC IAM repository with exact Java String / MySQL binary identity comparison semantics. */
@Repository
public class IamUserRepository {

    private static final Set<String> REPORT_PERMISSION_CODES = Set.of(
            "BUDGET_VIEW", "BUDGET_EDIT",
            "CONTRACT_VIEW", "CONTRACT_EDIT",
            "INCIDENT_VIEW", "INCIDENT_EDIT",
            "OVERVIEW_VIEW");

    private final JdbcTemplate jdbcTemplate;

    public IamUserRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<IamPrincipal> findActivePrincipalByUsername(String username) {
        List<UserRow> users = jdbcTemplate.query("""
                SELECT id, username, display_name, password_hash, status
                FROM iam_user
                WHERE username COLLATE utf8mb4_0900_bin = ? AND status = 'ACTIVE'
                """, userRowMapper(), username);
        return users.stream().findFirst().map(this::principal);
    }

    public Optional<IamPrincipal> findActivePrincipalById(UserId userId) {
        List<UserRow> users = jdbcTemplate.query("""
                SELECT id, username, display_name, password_hash, status
                FROM iam_user
                WHERE id = ? AND status = 'ACTIVE'
                """, userRowMapper(), userId.toString());
        return users.stream().findFirst().map(this::principal);
    }

    public Optional<String> findActivePasswordHash(UserId userId) {
        return jdbcTemplate.query("""
                SELECT password_hash FROM iam_user WHERE id = ? AND status = 'ACTIVE'
                """, (resultSet, rowNum) -> resultSet.getString(1), userId.toString()).stream().findFirst();
    }

    public boolean anyUserExists() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM iam_user", Integer.class);
        return count != null && count > 0;
    }

    public void createUser(UserId id, String username, String displayName, String passwordHash) {
        jdbcTemplate.update("""
                INSERT INTO iam_user (id, username, display_name, password_hash, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, id.toString(), username, displayName, passwordHash);
    }

    public void ensureRole(String roleId, String roleCode, String displayName) {
        jdbcTemplate.update("""
                INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
                VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE display_name = VALUES(display_name), updated_at = VALUES(updated_at)
                """, roleId, roleCode, displayName);
    }

    public void ensurePermission(String permissionId, String permissionCode, String displayName) {
        jdbcTemplate.update("""
                INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
                VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE display_name = VALUES(display_name), updated_at = VALUES(updated_at)
                """, permissionId, permissionCode, displayName);
    }

    public void grantRole(UserId userId, String roleCode) {
        jdbcTemplate.update("""
                INSERT INTO user_role (user_id, role_id, granted_at)
                SELECT ?, id, UTC_TIMESTAMP(6) FROM iam_role WHERE role_code = ?
                """, userId.toString(), roleCode);
    }

    public void grantRolePermission(String roleCode, String permissionCode) {
        jdbcTemplate.update("""
                INSERT IGNORE INTO role_permission (role_id, permission_id, granted_at)
                SELECT r.id, p.id, UTC_TIMESTAMP(6)
                FROM iam_role r JOIN iam_permission p
                WHERE r.role_code = ? AND p.permission_code = ?
                """, roleCode, permissionCode);
    }

    public void grantAllScope(UserId userId) {
        jdbcTemplate.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'ALL', NULL, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), userId.toString());
    }

    private IamPrincipal principal(UserRow user) {
        Set<String> roles = Set.copyOf(jdbcTemplate.queryForList("""
                SELECT r.role_code FROM iam_role r
                JOIN user_role ur ON ur.role_id = r.id
                WHERE ur.user_id = ?
                """, String.class, user.id()));
        Set<String> rolePermissions = Set.copyOf(jdbcTemplate.queryForList("""
                SELECT DISTINCT p.permission_code FROM iam_permission p
                JOIN role_permission rp ON rp.permission_id = p.id
                JOIN user_role ur ON ur.role_id = rp.role_id
                WHERE ur.user_id = ?
                """, String.class, user.id()));
        List<String> explicitReportPermissions = jdbcTemplate.queryForList("""
                SELECT p.permission_code
                FROM user_report_permission_profile profile
                JOIN user_report_permission urp ON urp.user_id = profile.user_id
                JOIN iam_permission p ON p.id = urp.permission_id
                WHERE profile.user_id = ?
                """, String.class, user.id());
        Set<String> permissions = explicitReportPermissions.isEmpty()
                ? rolePermissions
                : mergeNonReportRolePermissions(rolePermissions, explicitReportPermissions);
        List<ScopeRow> scopes = jdbcTemplate.query("""
                SELECT scope_type, scope_target_id FROM user_data_scope WHERE user_id = ?
                """, (resultSet, rowNum) -> new ScopeRow(
                resultSet.getString("scope_type"), resultSet.getString("scope_target_id")), user.id());
        boolean all = scopes.stream().anyMatch(scope -> scope.type().equals("ALL"));
        Set<UUID> departments = scopeIds(scopes, "DEPARTMENT");
        Set<UUID> groups = scopeIds(scopes, "BUSINESS_GROUP");
        Set<UUID> owners = scopeIds(scopes, "OWNER");
        return new IamPrincipal(
                UserId.parse(user.id()), user.username(), user.displayName(), user.passwordHash(), roles, permissions,
                DataScopeContext.of(all, departments, groups, owners), true);
    }

    private Set<String> mergeNonReportRolePermissions(
            Set<String> rolePermissions,
            List<String> explicitReportPermissions) {
        java.util.HashSet<String> merged = new java.util.HashSet<>(rolePermissions);
        merged.removeAll(REPORT_PERMISSION_CODES);
        merged.addAll(explicitReportPermissions);
        return Set.copyOf(merged);
    }

    private Set<UUID> scopeIds(List<ScopeRow> scopes, String type) {
        return scopes.stream()
                .filter(scope -> type.equals(scope.type()))
                .map(ScopeRow::targetId)
                .map(UUID::fromString)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private RowMapper<UserRow> userRowMapper() {
        return (resultSet, rowNum) -> new UserRow(
                resultSet.getString("id"), resultSet.getString("username"), resultSet.getString("display_name"),
                resultSet.getString("password_hash"), resultSet.getString("status"));
    }

    private record UserRow(String id, String username, String displayName, String passwordHash, String status) { }
    private record ScopeRow(String type, String targetId) { }
}
