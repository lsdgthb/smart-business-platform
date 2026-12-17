-- Payment facts remain on contract_execution_line. This migration only expands the allocation
-- target so legacy monthly arrangements and the month-free DETAIL model can coexist safely.
ALTER TABLE contract_payment_allocation
    ADD COLUMN budget_contract_detail_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL
        AFTER budget_monthly_detail_id,
    ADD COLUMN legacy_monthly_detail_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL
        AFTER budget_contract_detail_id,
    ADD COLUMN target_model VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL DEFAULT 'LEGACY_MONTHLY' AFTER legacy_monthly_detail_id;

-- Preserve the original legacy target before changing any current target.
UPDATE contract_payment_allocation
SET legacy_monthly_detail_id = budget_monthly_detail_id;

ALTER TABLE contract_payment_allocation
    MODIFY COLUMN budget_monthly_detail_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL;

-- A legacy monthly target is verified only when the same budget project and contract have exactly
-- one active DETAIL target. Zero or multiple candidates remain legacy; no month/amount guesswork.
UPDATE contract_payment_allocation allocation
JOIN budget_monthly_detail monthly
  ON monthly.fiscal_year = allocation.fiscal_year
 AND monthly.id = allocation.budget_monthly_detail_id
JOIN (
    SELECT detail.budget_fiscal_year,
           detail.budget_project_id,
           detail.contract_fiscal_year,
           detail.contract_id,
           MIN(detail.id) AS verified_detail_id
    FROM budget_contract_detail detail
    WHERE detail.active = TRUE
    GROUP BY detail.budget_fiscal_year, detail.budget_project_id,
             detail.contract_fiscal_year, detail.contract_id
    HAVING COUNT(*) = 1
) verified
  ON verified.budget_fiscal_year = monthly.fiscal_year
 AND verified.budget_project_id = monthly.budget_project_id
 AND verified.contract_fiscal_year = monthly.fiscal_year
 AND verified.contract_id = monthly.contract_id
SET allocation.budget_contract_detail_id = verified.verified_detail_id,
    allocation.budget_monthly_detail_id = NULL,
    allocation.target_model = 'CONTRACT_DETAIL';

ALTER TABLE contract_payment_allocation
    ADD KEY idx_payment_allocation_detail_active
        (budget_contract_detail_id, active, id),
    ADD KEY idx_payment_allocation_legacy_monthly
        (legacy_monthly_detail_id, id),
    ADD CONSTRAINT fk_payment_allocation_contract_detail
        FOREIGN KEY (fiscal_year, budget_contract_detail_id)
        REFERENCES budget_contract_detail (budget_fiscal_year, id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_payment_allocation_legacy_monthly
        FOREIGN KEY (fiscal_year, legacy_monthly_detail_id)
        REFERENCES budget_monthly_detail (fiscal_year, id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_payment_allocation_target_model
        CHECK (target_model IN ('LEGACY_MONTHLY', 'CONTRACT_DETAIL')),
    ADD CONSTRAINT ck_payment_allocation_exactly_one_target
        CHECK (
            (target_model = 'LEGACY_MONTHLY'
             AND budget_monthly_detail_id IS NOT NULL
             AND budget_contract_detail_id IS NULL)
            OR
            (target_model = 'CONTRACT_DETAIL'
             AND budget_monthly_detail_id IS NULL
             AND budget_contract_detail_id IS NOT NULL)
        );
