-- Contract numbers are normalized by ContractNumber in the application layer before persistence.
-- The raw input is retained for display, while the normalized value is globally unique.
CREATE TABLE contract (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fiscal_year SMALLINT UNSIGNED NOT NULL,
    contract_number_raw VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    contract_number_normalized VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    name VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    counterparty VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    signed_date DATE NULL,
    effective_start_date DATE NULL,
    expiration_date DATE NULL,
    total_amount_cents BIGINT UNSIGNED NULL,
    payable_amount_cents BIGINT UNSIGNED NULL,
    archive_status_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    contract_status_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    auto_renew_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    exposure_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    accrual_status_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    last_year_accrual_cents BIGINT UNSIGNED NULL,
    current_year_accrual_cents BIGINT UNSIGNED NULL,
    current_year_budget_cents BIGINT UNSIGNED NULL,
    write_off_amount_cents BIGINT UNSIGNED NULL,
    procurement_major_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    procurement_minor_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    procurement_five_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    tb1_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    tb2_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    tb3_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    department_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    business_group_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    owner_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    created_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_contract_number_normalized (contract_number_normalized),
    KEY idx_contract_year_active (fiscal_year, active, id),
    KEY idx_contract_year_expiration (fiscal_year, expiration_date, id),
    KEY idx_contract_year_status (fiscal_year, contract_status_code, id),
    KEY idx_contract_scope_department (department_id),
    KEY idx_contract_scope_business_group (business_group_id),
    KEY idx_contract_scope_owner (owner_id),
    CONSTRAINT fk_contract_fiscal_year FOREIGN KEY (fiscal_year)
        REFERENCES fiscal_year (fiscal_year) ON DELETE RESTRICT,
    CONSTRAINT ck_contract_active CHECK (active IN (FALSE, TRUE)),
    CONSTRAINT ck_contract_name_not_blank CHECK (CHAR_LENGTH(TRIM(name)) > 0),
    CONSTRAINT ck_contract_effective_dates CHECK (
        effective_start_date IS NULL OR expiration_date IS NULL OR effective_start_date <= expiration_date
    )
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

-- This table is the sole persisted source of actual payment facts. Future payment-allocation rows
-- must reference execution_line.id rather than copying payment dates, statuses, or amounts.
CREATE TABLE contract_execution_line (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    contract_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    sort_order INT UNSIGNED NOT NULL DEFAULT 0,
    payment_stage_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    payment_status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    expected_payment_date DATE NULL,
    actual_payment_date DATE NULL,
    payment_amount_cents BIGINT UNSIGNED NULL,
    tax_included_amount_cents BIGINT UNSIGNED NULL,
    tax_excluded_amount_cents BIGINT UNSIGNED NULL,
    input_tax_amount_cents BIGINT UNSIGNED NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    created_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (id),
    KEY idx_contract_execution_line_contract_active_sort (contract_id, active, sort_order, id),
    KEY idx_contract_execution_line_paid (payment_status, actual_payment_date),
    CONSTRAINT fk_contract_execution_line_contract FOREIGN KEY (contract_id)
        REFERENCES contract (id) ON DELETE RESTRICT,
    CONSTRAINT ck_contract_execution_line_active CHECK (active IN (FALSE, TRUE)),
    CONSTRAINT ck_contract_execution_line_paid_cannot_retire CHECK (active OR payment_status = 'UNPAID'),
    CONSTRAINT ck_contract_execution_line_payment_status CHECK (payment_status IN ('PAID', 'UNPAID')),
    CONSTRAINT ck_contract_execution_line_paid_facts CHECK (
        (payment_status = 'PAID' AND actual_payment_date IS NOT NULL AND payment_amount_cents IS NOT NULL)
        OR (payment_status = 'UNPAID' AND actual_payment_date IS NULL AND payment_amount_cents IS NULL)
    ),
    CONSTRAINT ck_contract_execution_line_tax_relation CHECK (
        tax_included_amount_cents IS NULL OR tax_excluded_amount_cents IS NULL OR input_tax_amount_cents IS NULL
        OR tax_included_amount_cents = tax_excluded_amount_cents + input_tax_amount_cents
    )
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
VALUES
    ('cf5dc323-a99f-4ebc-bfc6-6d0e3c0c5003', 'CONTRACT_VIEW', 'Contract view', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
    ('cf5dc323-a99f-4ebc-bfc6-6d0e3c0c5004', 'CONTRACT_EDIT', 'Contract edit', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
ON DUPLICATE KEY UPDATE
    display_name = VALUES(display_name),
    updated_at = VALUES(updated_at);

INSERT IGNORE INTO role_permission (role_id, permission_id, granted_at)
SELECT r.id, p.id, UTC_TIMESTAMP(6)
FROM iam_role r
JOIN iam_permission p ON p.permission_code IN ('CONTRACT_VIEW', 'CONTRACT_EDIT')
WHERE r.role_code = 'PLATFORM_ADMIN';
