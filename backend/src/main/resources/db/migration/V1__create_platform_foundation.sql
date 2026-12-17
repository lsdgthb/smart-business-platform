CREATE TABLE audit_event (
    id CHAR(36) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    request_id VARCHAR(128) NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    entity_type VARCHAR(100) NOT NULL,
    entity_id VARCHAR(128) NOT NULL,
    action VARCHAR(100) NOT NULL,
    outcome VARCHAR(64) NOT NULL,
    before_json JSON NULL,
    after_json JSON NULL,
    metadata_json JSON NULL,
    request_hash CHAR(64) NOT NULL,
    response_hash CHAR(64) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_audit_event_request_id (request_id),
    KEY idx_audit_event_actor_occurred_at (actor_id, occurred_at),
    KEY idx_audit_event_entity_occurred_at (entity_type, entity_id, occurred_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE idempotency_record (
    actor_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    route VARCHAR(255) COLLATE utf8mb4_bin NOT NULL,
    idempotency_key VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    request_hash CHAR(64) NOT NULL,
    state VARCHAR(16) NOT NULL,
    result_json JSON NULL,
    created_at DATETIME(6) NOT NULL,
    completed_at DATETIME(6) NULL,
    PRIMARY KEY (actor_id, route, idempotency_key),
    KEY idx_idempotency_record_created_at (created_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;
