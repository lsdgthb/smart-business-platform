ALTER TABLE iam_user
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0 AFTER status;

CREATE TABLE user_report_permission_profile (
    user_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (user_id),
    CONSTRAINT fk_user_report_permission_profile_user
        FOREIGN KEY (user_id) REFERENCES iam_user (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = ascii
  COLLATE = ascii_bin;

CREATE TABLE user_report_permission (
    user_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    permission_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    granted_at DATETIME(6) NOT NULL,
    PRIMARY KEY (user_id, permission_id),
    CONSTRAINT fk_user_report_permission_user
        FOREIGN KEY (user_id) REFERENCES iam_user (id),
    CONSTRAINT fk_user_report_permission_permission
        FOREIGN KEY (permission_id) REFERENCES iam_permission (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = ascii
  COLLATE = ascii_bin;

INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
VALUES ('cf5dc323-a99f-4ebc-bfc6-6d0e3c0c5013', 'OVERVIEW_VIEW', '经营概览查看', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
ON DUPLICATE KEY UPDATE display_name = VALUES(display_name), updated_at = VALUES(updated_at);

INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
VALUES ('af5dc323-a99f-4ebc-bfc6-6d0e3c0c5013', 'PLATFORM_USER', '普通用户', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
ON DUPLICATE KEY UPDATE display_name = VALUES(display_name), updated_at = VALUES(updated_at);

INSERT IGNORE INTO role_permission (role_id, permission_id, granted_at)
SELECT r.id, p.id, UTC_TIMESTAMP(6)
FROM iam_role r
JOIN iam_permission p ON p.permission_code = 'OVERVIEW_VIEW'
WHERE r.role_code = 'PLATFORM_ADMIN';

-- Snapshot each legacy non-administrator's effective report permissions before switching that
-- account to a user-level profile. Scope rows are intentionally not touched.
INSERT IGNORE INTO user_report_permission_profile (user_id, created_at, updated_at)
SELECT DISTINCT u.id, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)
FROM iam_user u
JOIN user_role ur ON ur.user_id = u.id
JOIN role_permission rp ON rp.role_id = ur.role_id
JOIN iam_permission p ON p.id = rp.permission_id
WHERE p.permission_code IN (
    'BUDGET_VIEW', 'BUDGET_EDIT',
    'CONTRACT_VIEW', 'CONTRACT_EDIT',
    'INCIDENT_VIEW', 'INCIDENT_EDIT'
)
AND NOT EXISTS (
    SELECT 1
    FROM user_role administrator_user_role
    JOIN iam_role administrator_role ON administrator_role.id = administrator_user_role.role_id
    WHERE administrator_user_role.user_id = u.id
      AND administrator_role.role_code = 'PLATFORM_ADMIN'
);

INSERT IGNORE INTO user_report_permission (user_id, permission_id, granted_at)
SELECT DISTINCT profile.user_id, p.id, UTC_TIMESTAMP(6)
FROM user_report_permission_profile profile
JOIN user_role ur ON ur.user_id = profile.user_id
JOIN role_permission rp ON rp.role_id = ur.role_id
JOIN iam_permission p ON p.id = rp.permission_id
WHERE p.permission_code IN (
    'BUDGET_VIEW', 'BUDGET_EDIT',
    'CONTRACT_VIEW', 'CONTRACT_EDIT',
    'INCIDENT_VIEW', 'INCIDENT_EDIT'
);

INSERT IGNORE INTO user_report_permission (user_id, permission_id, granted_at)
SELECT DISTINCT profile.user_id, overview.id, UTC_TIMESTAMP(6)
FROM user_report_permission_profile profile
JOIN user_report_permission existing ON existing.user_id = profile.user_id
JOIN iam_permission source_permission ON source_permission.id = existing.permission_id
JOIN iam_permission overview ON overview.permission_code = 'OVERVIEW_VIEW'
WHERE source_permission.permission_code IN ('BUDGET_VIEW', 'CONTRACT_VIEW', 'INCIDENT_VIEW');
