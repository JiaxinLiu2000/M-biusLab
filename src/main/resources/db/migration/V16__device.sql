-- S14 Devices (hardware / external software), operation-right grants and the command journal.

CREATE TABLE IF NOT EXISTS device (
    id          VARCHAR(80)  NOT NULL PRIMARY KEY,
    kind        VARCHAR(16)  NOT NULL,
    name        VARCHAR(200) NOT NULL,
    driver      VARCHAR(32)  NOT NULL,
    spec        JSON         NOT NULL,
    status      VARCHAR(16)  NOT NULL,
    icon_id     VARCHAR(80)  NULL,
    created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by  VARCHAR(80)  NOT NULL,
    updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by  VARCHAR(80)  NOT NULL,
    row_version INT          NOT NULL DEFAULT 0,
    deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at  DATETIME(3)  NULL,
    deleted_by  VARCHAR(80)  NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS device_grant (
    id          VARCHAR(40)   NOT NULL PRIMARY KEY,
    device_id   VARCHAR(80)   NOT NULL,
    agent_id    VARCHAR(80)   NOT NULL,
    scope       VARCHAR(8)    NOT NULL,
    status      VARCHAR(12)   NOT NULL,
    reason      VARCHAR(1000) NULL,
    decision_id VARCHAR(40)   NULL,
    expires_at  DATETIME(3)   NULL,
    -- non-null only while the grant is open (PENDING/GRANTED): enforces one open grant per (device, agent)
    open_key    VARCHAR(170) AS (CASE WHEN status IN ('PENDING', 'GRANTED') AND deleted = 0
                                      THEN CONCAT(device_id, '|', agent_id) END) STORED,
    created_at  DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by  VARCHAR(80)   NOT NULL,
    updated_at  DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by  VARCHAR(80)   NOT NULL,
    row_version INT           NOT NULL DEFAULT 0,
    deleted     TINYINT(1)    NOT NULL DEFAULT 0,
    deleted_at  DATETIME(3)   NULL,
    deleted_by  VARCHAR(80)   NULL,
    UNIQUE KEY uk_device_grant_open (open_key),
    INDEX idx_device_grant_status (status, expires_at),
    INDEX idx_device_grant_device (device_id, agent_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS device_command (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    command_id  VARCHAR(80)  NOT NULL,
    device_id   VARCHAR(80)  NOT NULL,
    agent_id    VARCHAR(80)  NOT NULL,
    command     VARCHAR(80)  NOT NULL,
    args        JSON         NULL,
    status      VARCHAR(12)  NOT NULL,
    result      JSON         NULL,
    error       VARCHAR(2000) NULL,
    duration_ms BIGINT       NOT NULL DEFAULT 0,
    created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    finished_at DATETIME(3)  NULL,
    UNIQUE KEY uk_device_command (command_id),
    INDEX idx_device_command_device (device_id, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
