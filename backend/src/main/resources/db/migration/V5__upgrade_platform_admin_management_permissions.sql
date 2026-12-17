-- Upgrade V2–V4 installations without creating roles, users, or credentials.
INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
VALUES
    ('cf5dc323-a99f-4ebc-bfc6-6d0e3c0c5001', 'YEAR_MANAGE', 'Year management', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
    ('cf5dc323-a99f-4ebc-bfc6-6d0e3c0c5002', 'DICTIONARY_MANAGE', 'Dictionary management', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
ON DUPLICATE KEY UPDATE
    display_name = VALUES(display_name),
    updated_at = VALUES(updated_at);

-- A missing PLATFORM_ADMIN role yields an intentional no-op.
INSERT IGNORE INTO role_permission (role_id, permission_id, granted_at)
SELECT r.id, p.id, UTC_TIMESTAMP(6)
FROM iam_role r
JOIN iam_permission p ON p.permission_code IN ('YEAR_MANAGE', 'DICTIONARY_MANAGE')
WHERE r.role_code = 'PLATFORM_ADMIN';
