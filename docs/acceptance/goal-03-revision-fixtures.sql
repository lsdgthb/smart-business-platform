-- Apply only after startup of the isolated Goal 03 review stack.
INSERT IGNORE INTO role_permission (role_id, permission_id, granted_at)
SELECT r.id, p.id, UTC_TIMESTAMP(6)
FROM iam_role r JOIN iam_permission p
WHERE r.role_code = 'E2E_RESTRICTED_ROLE' AND p.permission_code IN ('CONTRACT_VIEW', 'CONTRACT_EDIT')
   OR r.role_code = 'E2E_CONTRACT_ROLE' AND p.permission_code = 'CONTRACT_EDIT';

-- The E2E restricted user already receives department A from the initializer.
INSERT IGNORE INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
SELECT UUID(), ur.user_id, 'DEPARTMENT', 'b2b00000-0000-4000-8000-000000000002', UTC_TIMESTAMP(6)
FROM user_role ur JOIN iam_role r ON r.id = ur.role_id
WHERE r.role_code = 'E2E_RESTRICTED_ROLE';

UPDATE contract SET active = FALSE WHERE id = 'a2a00000-0000-4000-8000-000000000021';
