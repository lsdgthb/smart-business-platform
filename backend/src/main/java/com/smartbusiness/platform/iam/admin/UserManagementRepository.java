package com.smartbusiness.platform.iam.admin;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.smartbusiness.platform.iam.IamUserRepository;
import com.smartbusiness.platform.iam.UserId;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC persistence for the fixed ordinary-user role and per-user report permission profile. */
@Repository
public class UserManagementRepository {

    private final JdbcTemplate jdbcTemplate;
    private final IamUserRepository iamUserRepository;

    public UserManagementRepository(JdbcTemplate jdbcTemplate, IamUserRepository iamUserRepository) {
        this.jdbcTemplate = jdbcTemplate;
        this.iamUserRepository = iamUserRepository;
    }

    public ManagedUserPage findPage(String keyword, int page, int pageSize) {
        String search = escapeLike(keyword == null ? "" : keyword.trim());
        long total = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM iam_user
                WHERE status = 'ACTIVE'
                  AND (? = '' OR username LIKE CONCAT('%', ?, '%') ESCAPE '\\\\'
                       OR display_name LIKE CONCAT('%', ?, '%') ESCAPE '\\\\')
                """, Long.class, search, search, search);
        List<BaseUser> rows = jdbcTemplate.query("""
                SELECT id, username, display_name, version
                FROM iam_user
                WHERE status = 'ACTIVE'
                  AND (? = '' OR username LIKE CONCAT('%', ?, '%') ESCAPE '\\\\'
                       OR display_name LIKE CONCAT('%', ?, '%') ESCAPE '\\\\')
                ORDER BY created_at DESC, id DESC
                LIMIT ? OFFSET ?
                """, (resultSet, rowNumber) -> new BaseUser(
                        UUID.fromString(resultSet.getString("id")),
                        resultSet.getString("username"),
                        resultSet.getString("display_name"),
                        resultSet.getLong("version")),
                search, search, search, pageSize, (long) (page - 1) * pageSize);
        List<ManagedUser> items = rows.stream().map(this::toManagedUser).toList();
        return new ManagedUserPage(items, page, pageSize, total, (long) page * pageSize < total);
    }

    public ManagedUser createOrdinaryUser(
            UUID id,
            String username,
            String displayName,
            String passwordHash,
            Set<String> permissions) {
        jdbcTemplate.update("""
                INSERT INTO iam_user (id, username, display_name, password_hash, status, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, id.toString(), username, displayName, passwordHash);
        jdbcTemplate.update("""
                INSERT INTO user_role (user_id, role_id, granted_at)
                SELECT ?, id, UTC_TIMESTAMP(6) FROM iam_role WHERE role_code = 'PLATFORM_USER'
                """, id.toString());
        jdbcTemplate.update("""
                INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                VALUES (?, ?, 'ALL', NULL, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), id.toString());
        replacePermissions(id, permissions);
        return requireActive(id);
    }

    public ManagedUser updateOrdinaryUser(
            UUID id,
            String displayName,
            Set<String> permissions,
            long expectedVersion) {
        StoredUser current = requireStoredActive(id);
        requireOrdinary(current);
        int updated = jdbcTemplate.update("""
                UPDATE iam_user
                SET display_name = ?, version = version + 1, updated_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND status = 'ACTIVE' AND version = ?
                """, displayName, id.toString(), expectedVersion);
        requireUpdated(updated);
        replacePermissions(id, permissions);
        return requireActive(id);
    }

    public ManagedUser resetPassword(UUID id, String passwordHash, long expectedVersion) {
        StoredUser current = requireStoredActive(id);
        requireOrdinary(current);
        int updated = jdbcTemplate.update("""
                UPDATE iam_user
                SET password_hash = ?, version = version + 1, updated_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND status = 'ACTIVE' AND version = ?
                """, passwordHash, id.toString(), expectedVersion);
        requireUpdated(updated);
        return requireActive(id);
    }

    public DisabledUser disable(UUID id, long expectedVersion) {
        StoredUser current = requireStoredActive(id);
        requireOrdinary(current);
        int updated = jdbcTemplate.update("""
                UPDATE iam_user
                SET status = 'DISABLED', version = version + 1, updated_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND status = 'ACTIVE' AND version = ?
                """, id.toString(), expectedVersion);
        requireUpdated(updated);
        return new DisabledUser(id, current.username(), Long.toString(expectedVersion + 1));
    }

    private void replacePermissions(UUID userId, Set<String> permissions) {
        jdbcTemplate.update("""
                INSERT INTO user_report_permission_profile (user_id, created_at, updated_at)
                VALUES (?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE updated_at = VALUES(updated_at)
                """, userId.toString());
        jdbcTemplate.update("DELETE FROM user_report_permission WHERE user_id = ?", userId.toString());
        for (String permission : permissions) {
            int inserted = jdbcTemplate.update("""
                    INSERT INTO user_report_permission (user_id, permission_id, granted_at)
                    SELECT ?, id, UTC_TIMESTAMP(6) FROM iam_permission WHERE permission_code = ?
                    """, userId.toString(), permission);
            if (inserted != 1) {
                throw new IllegalStateException("Configured report permission is unavailable");
            }
        }
    }

    private ManagedUser requireActive(UUID id) {
        return findStoredActive(id).map(this::toManagedUser).orElseThrow(() -> notFound(id));
    }

    private StoredUser requireStoredActive(UUID id) {
        return findStoredActive(id).orElseThrow(() -> notFound(id));
    }

    private Optional<StoredUser> findStoredActive(UUID id) {
        List<BaseUser> rows = jdbcTemplate.query("""
                SELECT id, username, display_name, version
                FROM iam_user WHERE id = ? AND status = 'ACTIVE'
                FOR UPDATE
                """, (resultSet, rowNumber) -> new BaseUser(
                        UUID.fromString(resultSet.getString("id")),
                        resultSet.getString("username"),
                        resultSet.getString("display_name"),
                        resultSet.getLong("version")),
                id.toString());
        return rows.stream().findFirst().map(row -> {
            IamPrincipal principal = iamUserRepository
                    .findActivePrincipalById(new UserId(row.id()))
                    .orElseThrow(() -> notFound(row.id()));
            return new StoredUser(
                    row.id(), row.username(), row.displayName(), row.version(),
                    principal.roles(), principal.permissions());
        });
    }

    private ManagedUser toManagedUser(BaseUser row) {
        IamPrincipal principal = iamUserRepository.findActivePrincipalById(new UserId(row.id())).orElseThrow();
        boolean administrator = isAdministrator(principal.roles(), principal.permissions());
        Set<String> reportPermissions = principal.permissions().stream()
                .filter(ReportPermissionPolicy.ALLOWED::contains)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new ManagedUser(
                row.id(), row.username(), row.displayName(), administrator ? "管理员" : "普通用户",
                reportPermissions, !administrator, Long.toString(row.version()));
    }

    private ManagedUser toManagedUser(StoredUser row) {
        boolean administrator = isAdministrator(row.roles(), row.permissions());
        Set<String> reportPermissions = row.permissions().stream()
                .filter(ReportPermissionPolicy.ALLOWED::contains)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new ManagedUser(
                row.id(), row.username(), row.displayName(), administrator ? "管理员" : "普通用户",
                reportPermissions, !administrator, Long.toString(row.version()));
    }

    private void requireOrdinary(StoredUser user) {
        if (isAdministrator(user.roles(), user.permissions())) {
            throw new com.smartbusiness.platform.common.api.BusinessException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "ADMIN_USER_PROTECTED");
        }
    }

    private boolean isAdministrator(Set<String> roles, Set<String> permissions) {
        return roles.contains("PLATFORM_ADMIN") || permissions.contains("IAM_ADMIN");
    }

    private void requireUpdated(int updated) {
        if (updated != 1) {
            throw new org.springframework.dao.OptimisticLockingFailureException("User version changed");
        }
    }

    private RuntimeException notFound(UUID id) {
        return new com.smartbusiness.platform.common.api.BusinessException(
                org.springframework.http.HttpStatus.NOT_FOUND, "USER_NOT_FOUND");
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private record BaseUser(UUID id, String username, String displayName, long version) {
    }

    private record StoredUser(
            UUID id,
            String username,
            String displayName,
            long version,
            Set<String> roles,
            Set<String> permissions) {
    }

    public record DisabledUser(UUID id, String username, String version) {
    }
}
