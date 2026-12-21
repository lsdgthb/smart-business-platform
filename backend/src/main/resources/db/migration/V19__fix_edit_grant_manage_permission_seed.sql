-- 修复 V18 的种子缺陷：V18 复用了已被 DICTIONARY_MANAGE 占用的固定 UUID，
-- ON DUPLICATE KEY UPDATE 只改了字典权限的显示名、没有创建新权限。
-- 此处恢复字典权限显示名，并以未占用的 UUID 幂等创建 EDIT_GRANT_MANAGE。
UPDATE iam_permission
SET display_name = 'Dictionary management', updated_at = UTC_TIMESTAMP(6)
WHERE id = 'cf5dc323-a99f-4ebc-bfc6-6d0e3c0c5002' AND permission_code = 'DICTIONARY_MANAGE';

INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
SELECT 'a1e2c3d4-5f60-4a7b-8c9d-0e1f2a3b4c5d', 'EDIT_GRANT_MANAGE', 'Edit grant management', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)
WHERE NOT EXISTS (SELECT 1 FROM iam_permission WHERE permission_code = 'EDIT_GRANT_MANAGE');

INSERT IGNORE INTO role_permission (role_id, permission_id, granted_at)
SELECT r.id, p.id, UTC_TIMESTAMP(6)
FROM iam_role r
JOIN iam_permission p ON p.permission_code = 'EDIT_GRANT_MANAGE'
WHERE r.role_code = 'PLATFORM_ADMIN';
