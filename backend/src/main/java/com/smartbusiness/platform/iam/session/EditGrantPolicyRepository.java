package com.smartbusiness.platform.iam.session;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 管理员按用户配置的编辑授权策略存储。 */
@Repository
public class EditGrantPolicyRepository {

    private final JdbcTemplate jdbcTemplate;

    public EditGrantPolicyRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<EditGrantPolicy> findByUserId(UUID userId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT user_id, code_hash, grant_expires_at, granted_until
                FROM user_edit_grant_policy
                WHERE user_id = ?
                """, userId.toString());
        if (rows.isEmpty()) return Optional.empty();
        return Optional.of(policy(rows.get(0)));
    }

    public List<Map<String, Object>> listUsers(String search) {
        String pattern = search == null || search.isBlank() ? null : "%" + search.trim() + "%";
        if (pattern == null) {
            return jdbcTemplate.queryForList("""
                    SELECT u.id, u.username, u.display_name, u.status,
                           (p.code_hash IS NOT NULL) AS has_code, p.grant_expires_at, p.updated_at AS policy_updated_at
                    FROM iam_user u
                    LEFT JOIN user_edit_grant_policy p ON p.user_id = u.id
                    ORDER BY u.username
                    LIMIT 200
                    """);
        }
        return jdbcTemplate.queryForList("""
                SELECT u.id, u.username, u.display_name, u.status,
                       (p.code_hash IS NOT NULL) AS has_code, p.grant_expires_at, p.updated_at AS policy_updated_at
                FROM iam_user u
                LEFT JOIN user_edit_grant_policy p ON p.user_id = u.id
                WHERE u.username LIKE ? OR u.display_name LIKE ?
                ORDER BY u.username
                LIMIT 200
                """, pattern, pattern);
    }

    /** 设置或清除随机编辑密码；已存在策略行时仅覆盖密码字段，不动截止时间。换码即要求重新解锁。 */
    public void upsertCodeHash(UUID userId, String codeHash, String actorId) {
        jdbcTemplate.update("""
                INSERT INTO user_edit_grant_policy
                    (id, user_id, code_hash, grant_expires_at, granted_until, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, ?, NULL, NULL, 0, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                ON DUPLICATE KEY UPDATE
                    code_hash = VALUES(code_hash),
                    granted_until = NULL,
                    updated_at = VALUES(updated_at),
                    updated_by = VALUES(updated_by),
                    version = version + 1
                """, UUID.randomUUID().toString(), userId.toString(), codeHash, actorId, actorId);
    }

    /** 记录本次解锁的持久到期时间，使授权在会话失效或重新登录后依然有效。 */
    public void setGrantedUntil(UUID userId, Instant expiresAt, String actorId) {
        jdbcTemplate.update("""
                INSERT INTO user_edit_grant_policy
                    (id, user_id, code_hash, grant_expires_at, granted_until, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, NULL, NULL, ?, 0, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                ON DUPLICATE KEY UPDATE
                    granted_until = VALUES(granted_until),
                    updated_at = VALUES(updated_at),
                    updated_by = VALUES(updated_by),
                    version = version + 1
                """, UUID.randomUUID().toString(), userId.toString(), expiresAt, actorId, actorId);
    }

    /** 设置或清除授权截止时间；不改密码字段。 */
    public void upsertDeadline(UUID userId, Instant deadline, String actorId) {
        jdbcTemplate.update("""
                INSERT INTO user_edit_grant_policy
                    (id, user_id, code_hash, grant_expires_at, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, NULL, ?, 0, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                ON DUPLICATE KEY UPDATE
                    grant_expires_at = VALUES(grant_expires_at),
                    updated_at = VALUES(updated_at),
                    updated_by = VALUES(updated_by),
                    version = version + 1
                """, UUID.randomUUID().toString(), userId.toString(), deadline, actorId, actorId);
    }

    private EditGrantPolicy policy(Map<String, Object> row) {
        return new EditGrantPolicy(
                UUID.fromString(String.valueOf(row.get("user_id"))),
                row.get("code_hash") == null ? null : String.valueOf(row.get("code_hash")),
                toInstant(row.get("grant_expires_at")),
                toInstant(row.get("granted_until")));
    }

    /** MySQL 驱动可能返回 Timestamp 或 LocalDateTime，统一转 Instant（库内存 UTC）。 */
    public static Instant toInstant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant instant) return instant;
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toInstant();
        if (value instanceof java.time.LocalDateTime localDateTime) return localDateTime.toInstant(java.time.ZoneOffset.UTC);
        if (value instanceof java.time.OffsetDateTime offsetDateTime) return offsetDateTime.toInstant();
        return Instant.parse(value.toString());
    }
}
