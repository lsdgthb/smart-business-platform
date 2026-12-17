-- Apply only in the isolated review schema, with Flyway stopped at V11.
INSERT INTO contract_execution_line (
    id, contract_id, sort_order, payment_status, actual_payment_date, payment_amount_cents,
    tax_included_amount_cents, tax_excluded_amount_cents, input_tax_amount_cents,
    created_at, created_by, updated_at, updated_by
) VALUES
    ('a2a00000-0000-4000-8000-000000000061', 'a2a00000-0000-4000-8000-000000000021', 10,
     'PAID', '2026-03-01', 10000, NULL, NULL, 600, UTC_TIMESTAMP(6), 'GOAL02_REVIEW', UTC_TIMESTAMP(6), 'GOAL02_REVIEW'),
    ('a2a00000-0000-4000-8000-000000000062', 'a2a00000-0000-4000-8000-000000000021', 20,
     'PAID', '2026-03-02', 8000, 10000, 9400, 600, UTC_TIMESTAMP(6), 'GOAL02_REVIEW', UTC_TIMESTAMP(6), 'GOAL02_REVIEW'),
    ('a2a00000-0000-4000-8000-000000000063', 'a2a00000-0000-4000-8000-000000000021', 30,
     'PAID', '2026-03-03', 10000, 10000, 6000, 4000, UTC_TIMESTAMP(6), 'GOAL02_REVIEW', UTC_TIMESTAMP(6), 'GOAL02_REVIEW'),
    ('a2a00000-0000-4000-8000-000000000064', 'a2a00000-0000-4000-8000-000000000021', 40,
     'PAID', '2026-03-04', 10000, 10000, 6000, 4000, UTC_TIMESTAMP(6), 'GOAL02_REVIEW', UTC_TIMESTAMP(6), 'GOAL02_REVIEW');

INSERT INTO budget_monthly_detail (
    id, fiscal_year, budget_project_id, month_code, contract_id, created_at, created_by, updated_at, updated_by
) VALUES (
    'a2a00000-0000-4000-8000-000000000065', 2026, 'a2a00000-0000-4000-8000-000000000011', 'JAN',
    'a2a00000-0000-4000-8000-000000000021', UTC_TIMESTAMP(6), 'GOAL02_REVIEW', UTC_TIMESTAMP(6), 'GOAL02_REVIEW'
);
