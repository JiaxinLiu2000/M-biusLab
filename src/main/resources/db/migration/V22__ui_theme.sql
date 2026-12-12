-- UI theme and layout: versioned, agent-modifiable, safety-reviewed documents (kind = 'theme' | 'layout').

CREATE TABLE IF NOT EXISTS ui_theme (
    id              VARCHAR(64)   NOT NULL PRIMARY KEY,
    kind            VARCHAR(16)   NOT NULL,
    version         INT           NOT NULL,
    project_id      VARCHAR(64)   NULL,
    content_json    MEDIUMTEXT    NOT NULL,
    status          VARCHAR(24)   NOT NULL,
    reason          VARCHAR(2000) NULL,
    reasons_json    TEXT          NULL,
    screenshot_path VARCHAR(1000) NULL,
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
    UNIQUE KEY uk_ui_theme_version (kind, version),
    INDEX idx_ui_theme_status (kind, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
