-- 管理员按用户管理编辑授权：随机生成的验证码式编辑密码 + 授权截止时间。
CREATE TABLE user_edit_grant_policy (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    code_hash VARCHAR(100) NULL,
    grant_expires_at DATETIME(6) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    created_by VARCHAR(128) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by VARCHAR(128) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_edit_grant_policy_user (user_id),
    CONSTRAINT fk_user_edit_grant_policy_user FOREIGN KEY (user_id) REFERENCES iam_user (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
VALUES ('cf5dc323-a99f-4ebc-bfc6-6d0e3c0c5002', 'EDIT_GRANT_MANAGE', 'Edit grant management', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
ON DUPLICATE KEY UPDATE display_name = VALUES(display_name), updated_at = VALUES(updated_at);

INSERT IGNORE INTO role_permission (role_id, permission_id, granted_at)
SELECT r.id, p.id, UTC_TIMESTAMP(6)
FROM iam_role r
JOIN iam_permission p ON p.permission_code = 'EDIT_GRANT_MANAGE'
WHERE r.role_code = 'PLATFORM_ADMIN';
