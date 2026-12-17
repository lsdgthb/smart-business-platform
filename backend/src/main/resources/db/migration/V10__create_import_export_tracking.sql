-- V10 deliberately follows V8 (business incidents) and V9 (API client data scope).
-- Uploaded workbook bytes are never retained: only a digest plus validated staging JSON are stored.
CREATE TABLE import_job (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    requested_by CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    module_code VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fiscal_year SMALLINT UNSIGNED NOT NULL,
    template_version VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    file_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status_code VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    row_count INT UNSIGNED NOT NULL DEFAULT 0,
    valid_row_count INT UNSIGNED NOT NULL DEFAULT 0,
    error_count INT UNSIGNED NOT NULL DEFAULT 0,
    error_summary VARCHAR(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    confirmation_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    confirmation_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    confirmed_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_import_job_requester_created (requested_by, created_at),
    KEY idx_import_job_status (status_code, created_at),
    CONSTRAINT fk_import_job_year FOREIGN KEY (fiscal_year) REFERENCES fiscal_year (fiscal_year) ON DELETE RESTRICT,
    CONSTRAINT ck_import_job_module CHECK (module_code IN ('BUDGET', 'CONTRACT')),
    CONSTRAINT ck_import_job_status CHECK (status_code IN ('UPLOADED', 'INVALID', 'VALIDATED', 'CONFIRMED')),
    CONSTRAINT ck_import_job_counts CHECK (valid_row_count <= row_count)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE import_staging_row (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    import_job_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `row_number` INT UNSIGNED NOT NULL,
    row_json JSON NOT NULL,
    row_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_import_staging_job_row (import_job_id, `row_number`),
    KEY idx_import_staging_job (import_job_id, id),
    CONSTRAINT fk_import_staging_job FOREIGN KEY (import_job_id) REFERENCES import_job (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE import_validation_error (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    import_job_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `row_number` INT UNSIGNED NOT NULL,
    column_name VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    error_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    message VARCHAR(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    PRIMARY KEY (id),
    KEY idx_import_error_job_row (import_job_id, `row_number`, id),
    CONSTRAINT fk_import_error_job FOREIGN KEY (import_job_id) REFERENCES import_job (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
