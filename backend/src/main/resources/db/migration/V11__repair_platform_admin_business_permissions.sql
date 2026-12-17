-- Repair pre-existing PLATFORM_ADMIN roles without creating any IAM principal, role, permission, or scope.
-- Missing roles or permissions intentionally produce no rows; the composite primary key makes re-execution safe.
INSERT IGNORE INTO role_permission (role_id, permission_id, granted_at)
SELECT r.id, p.id, UTC_TIMESTAMP(6)
FROM iam_role r
JOIN iam_permission p ON p.permission_code IN (
    'BUDGET_VIEW', 'BUDGET_EDIT',
    'CONTRACT_VIEW', 'CONTRACT_EDIT',
    'INCIDENT_VIEW', 'INCIDENT_EDIT'
)
WHERE r.role_code = 'PLATFORM_ADMIN';
