-- Explicit server-side data visibility mappings for non-human API clients. Clients without rows deny all.
CREATE TABLE api_client_data_scope (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    client_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    scope_type VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    scope_target_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_api_client_data_scope (client_id, scope_type, scope_target_id),
    KEY idx_api_client_data_scope_client (client_id),
    CONSTRAINT fk_api_client_data_scope_client FOREIGN KEY (client_id) REFERENCES api_client (id) ON DELETE RESTRICT,
    CONSTRAINT ck_api_client_data_scope_type CHECK (scope_type IN ('ALL', 'DEPARTMENT', 'BUSINESS_GROUP', 'OWNER')),
    CONSTRAINT ck_api_client_data_scope_target CHECK (
        (scope_type = 'ALL' AND scope_target_id IS NULL)
        OR (scope_type <> 'ALL' AND scope_target_id IS NOT NULL)
    )
) ENGINE = InnoDB
  DEFAULT CHARSET = ascii
  COLLATE = ascii_bin;
