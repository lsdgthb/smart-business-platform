-- Apply only to a disposable e2e-profile database after its fixture initializer.
INSERT IGNORE INTO role_permission (role_id, permission_id, granted_at)
SELECT r.id, p.id, UTC_TIMESTAMP(6)
FROM iam_role r JOIN iam_permission p
WHERE (r.role_code = 'E2E_CONTRACT_ROLE' AND p.permission_code IN ('CONTRACT_EDIT', 'YEAR_MANAGE'))
   OR (r.role_code = 'E2E_RESTRICTED_ROLE' AND p.permission_code = 'CONTRACT_VIEW');

INSERT IGNORE INTO dict_item (
    type_code, code, label_raw, parent_code, effective_from_year, effective_to_year,
    active, sort_order, version, created_at, created_by, updated_at, updated_by
) VALUES (
    'CONTRACT_STATUS', 'PENDING', '待完善', NULL, 2026, NULL,
    TRUE, 999, 0, UTC_TIMESTAMP(6), 'GOAL02_TEST', UTC_TIMESTAMP(6), 'GOAL02_TEST'
);
