-- Apply only to the disposable e2e-profile database after E2eFixtureInitializer completes.
-- IDs are fixed so the HTTP verifier can distinguish visible roots from hidden contract links.
-- Keep the connection character set explicit so UTF-8 fixture literals cannot be stored as mojibake.
SET NAMES utf8mb4 COLLATE utf8mb4_0900_ai_ci;

INSERT IGNORE INTO role_permission (role_id, permission_id, granted_at)
SELECT r.id, p.id, UTC_TIMESTAMP(6)
FROM iam_role r JOIN iam_permission p
WHERE (r.role_code = 'E2E_RESTRICTED_ROLE' AND p.permission_code = 'BUDGET_EDIT')
   OR (r.role_code = 'E2E_CONTRACT_ROLE' AND p.permission_code = 'CONTRACT_EDIT');

INSERT INTO fiscal_year (
    fiscal_year, status, version, created_at, created_by, updated_at, updated_by)
VALUES (2025, 'OPEN', 0, UTC_TIMESTAMP(6), 'GOAL04_TEST', UTC_TIMESTAMP(6), 'GOAL04_TEST')
ON DUPLICATE KEY UPDATE status = 'OPEN', updated_at = UTC_TIMESTAMP(6), updated_by = VALUES(updated_by);

INSERT INTO contract (
    id, fiscal_year, contract_number_raw, contract_number_normalized, name, active,
    department_id, version, created_at, created_by, updated_at, updated_by)
VALUES
    ('c4000000-0000-4000-8000-000000000001', 2025, 'G4-AUTH-2025', 'G4-AUTH-2025',
     'Goal 04 授权跨年合同', TRUE, 'a2a00000-0000-4000-8000-000000000001', 0,
     UTC_TIMESTAMP(6), 'GOAL04_TEST', UTC_TIMESTAMP(6), 'GOAL04_TEST'),
    ('c4000000-0000-4000-8000-000000000002', 2025, 'G4-BLOCKED-2025', 'G4-BLOCKED-2025',
     'Goal 04 权限外跨年合同', TRUE, 'b2b00000-0000-4000-8000-000000000002', 0,
     UTC_TIMESTAMP(6), 'GOAL04_TEST', UTC_TIMESTAMP(6), 'GOAL04_TEST'),
    ('c4000000-0000-4000-8000-000000000003', 2026, 'G4-LEGACY-2026', 'G4-LEGACY-2026',
     'Goal 04 历史月度合同', TRUE, 'a2a00000-0000-4000-8000-000000000001', 0,
     UTC_TIMESTAMP(6), 'GOAL04_TEST', UTC_TIMESTAMP(6), 'GOAL04_TEST')
ON DUPLICATE KEY UPDATE name = VALUES(name), active = TRUE, department_id = VALUES(department_id),
    updated_at = UTC_TIMESTAMP(6), updated_by = VALUES(updated_by);

INSERT INTO budget_project (
    id, fiscal_year, model_version, project_name, primary_category_code, secondary_category_code,
    project_start_date, expected_acceptance_date, annual_expected_expenditure_cents,
    quarter_one_total_cents, quarter_two_total_cents, quarter_three_total_cents, quarter_four_total_cents,
    write_off_amount_cents, legacy_annual_expected_expenditure_cents, legacy_project_write_off_cents,
    active, department_id, version, created_at, created_by, updated_at, updated_by)
VALUES
    ('d4000000-0000-4000-8000-000000000001', 2026, 'LEGACY', 'Goal 04 待转换历史预算',
     'CAT_1_OPERATIONS', 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS', '2026-01-01', '2026-12-31',
     12345678, 3000000, 3000000, 3000000, 3345678, 234567, 12345678, 234567,
     TRUE, 'a2a00000-0000-4000-8000-000000000001', 0,
     UTC_TIMESTAMP(6), 'GOAL04_TEST', UTC_TIMESTAMP(6), 'GOAL04_TEST'),
    ('d4000000-0000-4000-8000-000000000002', 2026, 'DETAIL', 'Goal 04 不可见旧关联预算',
     'CAT_1_OPERATIONS', 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS', '2026-01-01', '2026-12-31',
     70000, 17500, 17500, 17500, 17500, NULL, NULL, NULL,
     TRUE, 'a2a00000-0000-4000-8000-000000000001', 0,
     UTC_TIMESTAMP(6), 'GOAL04_TEST', UTC_TIMESTAMP(6), 'GOAL04_TEST')
ON DUPLICATE KEY UPDATE project_name = VALUES(project_name), model_version = VALUES(model_version),
    annual_expected_expenditure_cents = VALUES(annual_expected_expenditure_cents),
    legacy_annual_expected_expenditure_cents = VALUES(legacy_annual_expected_expenditure_cents),
    legacy_project_write_off_cents = VALUES(legacy_project_write_off_cents), active = TRUE,
    department_id = VALUES(department_id), updated_at = UTC_TIMESTAMP(6), updated_by = VALUES(updated_by);

INSERT INTO budget_monthly_detail (
    id, fiscal_year, budget_project_id, month_code, contract_id, planned_amount_cents,
    active, version, created_at, created_by, updated_at, updated_by)
VALUES (
    'e4000000-0000-4000-8000-000000000001', 2026,
    'd4000000-0000-4000-8000-000000000001', 'MONTH_03',
    'c4000000-0000-4000-8000-000000000003', 345678,
    TRUE, 0, UTC_TIMESTAMP(6), 'GOAL04_TEST', UTC_TIMESTAMP(6), 'GOAL04_TEST')
ON DUPLICATE KEY UPDATE planned_amount_cents = VALUES(planned_amount_cents), active = TRUE,
    updated_at = UTC_TIMESTAMP(6), updated_by = VALUES(updated_by);

INSERT INTO budget_contract_detail (
    id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,
    payment_status_code, payment_date, payment_amount_cents, write_off_amount_cents,
    write_off_date, execution_remarks, active, version, created_at, created_by, updated_at, updated_by)
VALUES (
    'e4000000-0000-4000-8000-000000000002', 2026,
    'd4000000-0000-4000-8000-000000000002', 2025,
    'c4000000-0000-4000-8000-000000000002', 'PAID', '2026-02-01', 70000, 10000,
    '2026-02-02', '历史不可见关联', TRUE, 0,
    UTC_TIMESTAMP(6), 'GOAL04_TEST', UTC_TIMESTAMP(6), 'GOAL04_TEST')
ON DUPLICATE KEY UPDATE payment_amount_cents = VALUES(payment_amount_cents),
    write_off_amount_cents = VALUES(write_off_amount_cents), execution_remarks = VALUES(execution_remarks),
    active = TRUE, updated_at = UTC_TIMESTAMP(6), updated_by = VALUES(updated_by);
