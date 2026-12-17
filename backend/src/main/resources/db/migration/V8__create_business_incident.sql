-- Business incidents are an auditable, soft-retired ledger. Associations are retained by RESTRICT
-- foreign keys so referenced contracts and budget projects cannot silently disappear or be retired.
CREATE TABLE business_incident (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fiscal_year SMALLINT UNSIGNED NOT NULL,
    title VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    occurred_on DATE NOT NULL,
    type_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    severity_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    description TEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    impact_description TEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    estimated_impact_cents BIGINT UNSIGNED NULL,
    responsible_person VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    responsible_department VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    measures_taken TEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    follow_up TEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    resolution TEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    resolved_at DATE NULL,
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
    UNIQUE KEY uk_business_incident_year_id (fiscal_year, id),
    KEY idx_business_incident_year_status_severity_date (fiscal_year, active, status_code, severity_code, occurred_on, id),
    KEY idx_business_incident_year_type (fiscal_year, active, type_code, id),
    KEY idx_business_incident_scope_department (department_id),
    KEY idx_business_incident_scope_business_group (business_group_id),
    KEY idx_business_incident_scope_owner (owner_id),
    CONSTRAINT fk_business_incident_fiscal_year FOREIGN KEY (fiscal_year)
        REFERENCES fiscal_year (fiscal_year) ON DELETE RESTRICT,
    CONSTRAINT ck_business_incident_active CHECK (active IN (FALSE, TRUE)),
    CONSTRAINT ck_business_incident_title_not_blank CHECK (CHAR_LENGTH(TRIM(title)) > 0),
    CONSTRAINT ck_business_incident_status CHECK (status_code IN ('PENDING', 'IN_PROGRESS', 'RESOLVED', 'CLOSED'))
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE incident_contract (
    incident_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fiscal_year SMALLINT UNSIGNED NOT NULL,
    contract_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME(6) NOT NULL,
    created_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    retired_at DATETIME(6) NULL,
    retired_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    PRIMARY KEY (incident_id, contract_id),
    KEY idx_incident_contract_contract (contract_id, incident_id),
    CONSTRAINT fk_incident_contract_incident FOREIGN KEY (fiscal_year, incident_id)
        REFERENCES business_incident (fiscal_year, id) ON DELETE RESTRICT,
    CONSTRAINT fk_incident_contract_contract FOREIGN KEY (fiscal_year, contract_id)
        REFERENCES contract (fiscal_year, id) ON DELETE RESTRICT,
    CONSTRAINT ck_incident_contract_active CHECK (active IN (FALSE, TRUE))
) ENGINE = InnoDB
  DEFAULT CHARSET = ascii
  COLLATE = ascii_bin;

CREATE TABLE incident_budget_project (
    incident_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fiscal_year SMALLINT UNSIGNED NOT NULL,
    budget_project_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME(6) NOT NULL,
    created_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    retired_at DATETIME(6) NULL,
    retired_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    PRIMARY KEY (incident_id, budget_project_id),
    KEY idx_incident_budget_project_project (budget_project_id, incident_id),
    CONSTRAINT fk_incident_budget_project_incident FOREIGN KEY (fiscal_year, incident_id)
        REFERENCES business_incident (fiscal_year, id) ON DELETE RESTRICT,
    CONSTRAINT fk_incident_budget_project_project FOREIGN KEY (fiscal_year, budget_project_id)
        REFERENCES budget_project (fiscal_year, id) ON DELETE RESTRICT,
    CONSTRAINT ck_incident_budget_project_active CHECK (active IN (FALSE, TRUE))
) ENGINE = InnoDB
  DEFAULT CHARSET = ascii
  COLLATE = ascii_bin;

INSERT INTO dict_item (
    type_code, code, label_raw, parent_code, effective_from_year, effective_to_year,
    active, sort_order, version, created_at, created_by, updated_at, updated_by
) VALUES
    ('INCIDENT_TYPE', 'OPERATIONAL', '运营异常', NULL, 2026, NULL, TRUE, 10, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('INCIDENT_TYPE', 'FINANCIAL', '财务异常', NULL, 2026, NULL, TRUE, 20, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('INCIDENT_TYPE', 'COMPLIANCE', '合规异常', NULL, 2026, NULL, TRUE, 30, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('INCIDENT_SEVERITY', 'LOW', '低', NULL, 2026, NULL, TRUE, 10, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('INCIDENT_SEVERITY', 'MEDIUM', '中', NULL, 2026, NULL, TRUE, 20, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('INCIDENT_SEVERITY', 'HIGH', '高', NULL, 2026, NULL, TRUE, 30, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
ON DUPLICATE KEY UPDATE
    label_raw = VALUES(label_raw), updated_at = VALUES(updated_at);

INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
VALUES
    ('cf5dc323-a99f-4ebc-bfc6-6d0e3c0c5011', 'INCIDENT_VIEW', 'Business incident view', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
    ('cf5dc323-a99f-4ebc-bfc6-6d0e3c0c5012', 'INCIDENT_EDIT', 'Business incident edit', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
ON DUPLICATE KEY UPDATE
    display_name = VALUES(display_name), updated_at = VALUES(updated_at);

INSERT IGNORE INTO role_permission (role_id, permission_id, granted_at)
SELECT r.id, p.id, UTC_TIMESTAMP(6)
FROM iam_role r
JOIN iam_permission p ON p.permission_code IN ('INCIDENT_VIEW', 'INCIDENT_EDIT')
WHERE r.role_code = 'PLATFORM_ADMIN';
