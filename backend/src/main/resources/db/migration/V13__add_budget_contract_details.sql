-- The legacy monthly model remains intact. V13 only expands the project root and adds the
-- month-free detail model so old workbooks and allocations keep their original meaning.
ALTER TABLE budget_project
    ADD COLUMN model_version VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'LEGACY',
    ADD COLUMN it_category_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN stock_status_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN previous_year_executed_cents BIGINT UNSIGNED NULL,
    ADD COLUMN project_amount_cents BIGINT UNSIGNED NULL,
    ADD COLUMN approval_amount_cents BIGINT UNSIGNED NULL,
    ADD COLUMN budget_amount_description TEXT NULL,
    ADD COLUMN fixed_asset_budget_excluding_tax_cents BIGINT UNSIGNED NULL,
    ADD COLUMN fixed_asset_budget_description TEXT NULL,
    ADD COLUMN fixed_asset_executed_cents BIGINT UNSIGNED NULL,
    ADD COLUMN remarks TEXT NULL,
    ADD COLUMN legacy_annual_expected_expenditure_cents BIGINT UNSIGNED NULL,
    ADD COLUMN legacy_project_write_off_cents BIGINT UNSIGNED NULL,
    ADD CONSTRAINT ck_budget_project_model_version
        CHECK (model_version IN ('LEGACY', 'DETAIL'));

-- Capture the final legacy financial facts before any project is explicitly converted.
UPDATE budget_project
SET legacy_annual_expected_expenditure_cents = annual_expected_expenditure_cents,
    legacy_project_write_off_cents = write_off_amount_cents;

CREATE TABLE budget_contract_detail (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    budget_fiscal_year SMALLINT UNSIGNED NOT NULL,
    budget_project_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    contract_fiscal_year SMALLINT UNSIGNED NOT NULL,
    contract_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payment_status_code VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payment_date DATE NULL,
    payment_amount_cents BIGINT UNSIGNED NULL,
    write_off_amount_cents BIGINT UNSIGNED NULL,
    write_off_date DATE NULL,
    execution_remarks TEXT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    created_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_budget_contract_detail_year_id (budget_fiscal_year, id),
    KEY idx_budget_contract_detail_project_active
        (budget_project_id, active, id),
    KEY idx_budget_contract_detail_contract_active
        (contract_id, active, budget_project_id, id),
    CONSTRAINT fk_budget_contract_detail_project
        FOREIGN KEY (budget_fiscal_year, budget_project_id)
        REFERENCES budget_project (fiscal_year, id) ON DELETE RESTRICT,
    CONSTRAINT fk_budget_contract_detail_contract
        FOREIGN KEY (contract_fiscal_year, contract_id)
        REFERENCES contract (fiscal_year, id) ON DELETE RESTRICT,
    CONSTRAINT ck_budget_contract_detail_payment_status
        CHECK (payment_status_code IN ('PAID', 'ACCRUED')),
    CONSTRAINT ck_budget_contract_detail_active CHECK (active IN (FALSE, TRUE))
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

INSERT INTO dict_type (
    type_code, label_raw, active, version, created_at, created_by, updated_at, updated_by)
VALUES (
    'BUDGET_IT_CATEGORY', '预算IT分类', TRUE, 0,
    UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
ON DUPLICATE KEY UPDATE
    label_raw = VALUES(label_raw),
    active = TRUE,
    updated_at = VALUES(updated_at),
    updated_by = VALUES(updated_by);

INSERT INTO dict_item (
    type_code, code, label_raw, parent_code, effective_from_year, effective_to_year,
    active, sort_order, version, created_at, created_by, updated_at, updated_by)
VALUES
    ('BUDGET_IT_CATEGORY', 'IT_XINCHUANG_REPLACEMENT', '信创替代建设', NULL, 2026, NULL,
     TRUE, 10, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('BUDGET_IT_CATEGORY', 'IT_INFRASTRUCTURE_OPERATIONS', '基础设施运维', NULL, 2026, NULL,
     TRUE, 20, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('BUDGET_IT_CATEGORY', 'IT_POSTAL_AND_MISCELLANEOUS', '（邮电、公杂）', NULL, 2026, NULL,
     TRUE, 30, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('BUDGET_IT_CATEGORY', 'IT_INFORMATION_SECURITY', '信息安全', NULL, 2026, NULL,
     TRUE, 40, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('BUDGET_IT_CATEGORY', 'IT_SYSTEM_OPERATIONS_AND_TOOLS', '系统运维与工具', NULL, 2026, NULL,
     TRUE, 50, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('BUDGET_IT_CATEGORY', 'IT_GOVERNANCE', 'IT治理', NULL, 2026, NULL,
     TRUE, 60, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('BUDGET_IT_CATEGORY', 'IT_DATA_CAPABILITY_BUILDING', '数据能力建设', NULL, 2026, NULL,
     TRUE, 70, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
ON DUPLICATE KEY UPDATE
    label_raw = VALUES(label_raw),
    parent_code = NULL,
    effective_from_year = VALUES(effective_from_year),
    effective_to_year = NULL,
    active = TRUE,
    sort_order = VALUES(sort_order),
    updated_at = VALUES(updated_at),
    updated_by = VALUES(updated_by);
