ALTER TABLE contract
    ADD COLUMN group_serial BIGINT NULL,
    ADD COLUMN vendor_group_name VARCHAR(255) NULL,
    ADD COLUMN project_owner_name VARCHAR(255) NULL,
    ADD COLUMN handler_name VARCHAR(255) NULL,
    ADD COLUMN signatory_name VARCHAR(255) NULL,
    ADD COLUMN original_copy_count INT UNSIGNED NULL,
    ADD COLUMN exposure_amount_cents BIGINT UNSIGNED NULL,
    ADD COLUMN executed_exposure_amount_cents BIGINT UNSIGNED NULL,
    ADD COLUMN request_department_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN cost_department_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN remarks LONGTEXT NULL;

UPDATE contract c
JOIN (
    SELECT id, ROW_NUMBER() OVER (ORDER BY created_at, id) AS group_serial
    FROM contract
) AS numbered ON numbered.id = c.id
SET c.group_serial = numbered.group_serial;

ALTER TABLE contract
    MODIFY COLUMN group_serial BIGINT NOT NULL AUTO_INCREMENT,
    ADD UNIQUE KEY uk_contract_group_serial (group_serial);

-- Serializes the application's maximum-plus-one allocation with the contract write.
CREATE TABLE contract_group_serial_guard (
    id TINYINT NOT NULL PRIMARY KEY,
    CONSTRAINT ck_contract_group_serial_guard CHECK (id = 1)
) ENGINE = InnoDB;

INSERT INTO contract_group_serial_guard (id) VALUES (1);

-- Root-level legacy financial facts remain on contract for explicitly attributed review.
ALTER TABLE contract_execution_line
    ADD COLUMN payment_clause_text LONGTEXT NULL,
    ADD COLUMN payable_amount_cents BIGINT UNSIGNED NULL,
    ADD COLUMN accrual_status_code VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN accrual_date DATE NULL,
    ADD COLUMN accrual_amount_cents BIGINT UNSIGNED NULL,
    ADD COLUMN clause_payment_status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN clause_payment_date DATE NULL,
    ADD CONSTRAINT ck_contract_execution_line_accrual_status
        CHECK (accrual_status_code IN ('ACCRUED', 'PAID')),
    ADD CONSTRAINT ck_contract_execution_line_clause_payment_status
        CHECK (clause_payment_status IN ('PAID', 'ACCRUED', 'NOT_REQUIRED'));
