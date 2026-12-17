CREATE TABLE fiscal_year (
    fiscal_year SMALLINT UNSIGNED NOT NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    created_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (fiscal_year),
    CONSTRAINT ck_fiscal_year_four_digits CHECK (fiscal_year BETWEEN 1000 AND 9999),
    CONSTRAINT ck_fiscal_year_status CHECK (status IN ('OPEN', 'CLOSED'))
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE dict_type (
    type_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    label_raw VARCHAR(160) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    created_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (type_code),
    CONSTRAINT ck_dict_type_code CHECK (type_code REGEXP '^[A-Z][A-Z0-9_]{0,63}$'),
    CONSTRAINT ck_dict_type_active CHECK (active IN (FALSE, TRUE))
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE dict_item (
    type_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    label_raw VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    parent_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    effective_from_year SMALLINT UNSIGNED NOT NULL,
    effective_to_year SMALLINT UNSIGNED NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order INT NOT NULL DEFAULT 0,
    version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    created_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (type_code, code),
    KEY idx_dict_item_candidates (type_code, active, effective_from_year, effective_to_year, sort_order, code),
    KEY idx_dict_item_parent (type_code, parent_code, active, sort_order, code),
    CONSTRAINT fk_dict_item_type FOREIGN KEY (type_code) REFERENCES dict_type (type_code),
    CONSTRAINT fk_dict_item_parent FOREIGN KEY (type_code, parent_code)
        REFERENCES dict_item (type_code, code),
    CONSTRAINT fk_dict_item_effective_from FOREIGN KEY (effective_from_year)
        REFERENCES fiscal_year (fiscal_year),
    CONSTRAINT fk_dict_item_effective_to FOREIGN KEY (effective_to_year)
        REFERENCES fiscal_year (fiscal_year),
    CONSTRAINT ck_dict_item_code CHECK (code REGEXP '^[A-Z][A-Z0-9_]{0,63}$'),
    CONSTRAINT ck_dict_item_active CHECK (active IN (FALSE, TRUE)),
    CONSTRAINT ck_dict_item_effective_range CHECK (
        effective_to_year IS NULL OR effective_to_year >= effective_from_year
    )
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;
