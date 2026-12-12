-- S20 UI extensions: agent-proposed frontend extensions (reviewed with a screenshot) and their applied versions.

CREATE TABLE IF NOT EXISTS ui_proposal (
    id              VARCHAR(64)   NOT NULL PRIMARY KEY,
    project_id      VARCHAR(64)   NULL,
    extension_id    VARCHAR(40)   NOT NULL,
    version         INT           NOT NULL,
    title           VARCHAR(200)  NOT NULL,
    description     VARCHAR(2000) NULL,
    files_json      MEDIUMTEXT    NOT NULL,
    status          VARCHAR(24)   NOT NULL,
    screenshot_path VARCHAR(1000) NULL,
    reasons_json    TEXT          NULL,
    decision_id     VARCHAR(64)   NULL,
    requested_by    VARCHAR(80)   NOT NULL,
    created_at      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by      VARCHAR(80)   NOT NULL,
    updated_at      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by      VARCHAR(80)   NOT NULL,
    row_version     INT           NOT NULL DEFAULT 0,
    deleted         TINYINT(1)    NOT NULL DEFAULT 0,
    deleted_at      DATETIME(3)   NULL,
    deleted_by      VARCHAR(80)   NULL,
    UNIQUE KEY uk_ui_proposal_version (extension_id, version),
    INDEX idx_ui_proposal_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS ui_extension_version (
    id           BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    extension_id VARCHAR(40)   NOT NULL,
    version      INT           NOT NULL,
    proposal_id  VARCHAR(64)   NOT NULL,
    archive_path VARCHAR(1000) NOT NULL,
    status       VARCHAR(16)   NOT NULL,
    created_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by   VARCHAR(80)   NOT NULL,
    updated_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by   VARCHAR(80)   NOT NULL,
    row_version  INT           NOT NULL DEFAULT 0,
    deleted      TINYINT(1)    NOT NULL DEFAULT 0,
    deleted_at   DATETIME(3)   NULL,
    deleted_by   VARCHAR(80)   NULL,
    UNIQUE KEY uk_ui_ext_version (extension_id, version),
    INDEX idx_ui_ext_status (extension_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
