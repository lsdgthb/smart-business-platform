-- Budget financial inputs remain raw user-entered values. Actual payment facts remain solely on
-- contract_execution_line and arrive at a budget project only through contract_payment_allocation.
ALTER TABLE contract
    ADD UNIQUE KEY uk_contract_year_id (fiscal_year, id);

CREATE TABLE budget_project (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fiscal_year SMALLINT UNSIGNED NOT NULL,
    project_name VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    primary_category_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    secondary_category_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    project_start_date DATE NULL,
    expected_acceptance_date DATE NULL,
    annual_expected_expenditure_cents BIGINT UNSIGNED NOT NULL,
    quarter_one_total_cents BIGINT UNSIGNED NOT NULL DEFAULT 0,
    quarter_two_total_cents BIGINT UNSIGNED NOT NULL DEFAULT 0,
    quarter_three_total_cents BIGINT UNSIGNED NOT NULL DEFAULT 0,
    quarter_four_total_cents BIGINT UNSIGNED NOT NULL DEFAULT 0,
    total_cents BIGINT UNSIGNED NULL,
    last_year_accrual_cents BIGINT UNSIGNED NULL,
    current_year_accrual_cents BIGINT UNSIGNED NULL,
    current_year_budget_cents BIGINT UNSIGNED NULL,
    write_off_amount_cents BIGINT UNSIGNED NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    department_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    business_group_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    owner_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    created_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_budget_project_year_id (fiscal_year, id),
    KEY idx_budget_project_year_active (fiscal_year, active, id),
    KEY idx_budget_project_scope_department (department_id),
    KEY idx_budget_project_scope_business_group (business_group_id),
    KEY idx_budget_project_scope_owner (owner_id),
    CONSTRAINT fk_budget_project_fiscal_year FOREIGN KEY (fiscal_year)
        REFERENCES fiscal_year (fiscal_year) ON DELETE RESTRICT,
    CONSTRAINT ck_budget_project_active CHECK (active IN (FALSE, TRUE)),
    CONSTRAINT ck_budget_project_name_not_blank CHECK (CHAR_LENGTH(TRIM(project_name)) > 0),
    CONSTRAINT ck_budget_project_capital_dates CHECK (
        project_start_date IS NULL OR expected_acceptance_date IS NULL
        OR project_start_date <= expected_acceptance_date
    )
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE budget_monthly_detail (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fiscal_year SMALLINT UNSIGNED NOT NULL,
    budget_project_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    month_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    contract_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    planned_amount_cents BIGINT UNSIGNED NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    created_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_budget_monthly_detail_year_id (fiscal_year, id),
    KEY idx_budget_monthly_detail_project_active (budget_project_id, active, month_code, id),
    KEY idx_budget_monthly_detail_contract_active (contract_id, active, id),
    CONSTRAINT fk_budget_monthly_detail_project FOREIGN KEY (fiscal_year, budget_project_id)
        REFERENCES budget_project (fiscal_year, id) ON DELETE RESTRICT,
    CONSTRAINT fk_budget_monthly_detail_contract FOREIGN KEY (fiscal_year, contract_id)
        REFERENCES contract (fiscal_year, id) ON DELETE RESTRICT,
    CONSTRAINT ck_budget_monthly_detail_active CHECK (active IN (FALSE, TRUE))
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE contract_payment_allocation (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fiscal_year SMALLINT UNSIGNED NOT NULL,
    budget_monthly_detail_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    execution_line_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    allocation_amount_cents BIGINT UNSIGNED NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    created_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (id),
    KEY idx_payment_allocation_execution_active (execution_line_id, active, id),
    KEY idx_payment_allocation_monthly_active (budget_monthly_detail_id, active, id),
    CONSTRAINT fk_payment_allocation_monthly_detail FOREIGN KEY (fiscal_year, budget_monthly_detail_id)
        REFERENCES budget_monthly_detail (fiscal_year, id) ON DELETE RESTRICT,
    CONSTRAINT fk_payment_allocation_execution_line FOREIGN KEY (execution_line_id)
        REFERENCES contract_execution_line (id) ON DELETE RESTRICT,
    CONSTRAINT ck_payment_allocation_active CHECK (active IN (FALSE, TRUE))
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
VALUES
    ('cf5dc323-a99f-4ebc-bfc6-6d0e3c0c5005', 'BUDGET_VIEW', 'Budget view', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
    ('cf5dc323-a99f-4ebc-bfc6-6d0e3c0c5006', 'BUDGET_EDIT', 'Budget edit', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
ON DUPLICATE KEY UPDATE
    display_name = VALUES(display_name),
    updated_at = VALUES(updated_at);

-- A missing PLATFORM_ADMIN role intentionally makes this an upgrade-safe no-op.
INSERT IGNORE INTO role_permission (role_id, permission_id, granted_at)
SELECT r.id, p.id, UTC_TIMESTAMP(6)
FROM iam_role r
JOIN iam_permission p ON p.permission_code IN ('BUDGET_VIEW', 'BUDGET_EDIT')
WHERE r.role_code = 'PLATFORM_ADMIN';
