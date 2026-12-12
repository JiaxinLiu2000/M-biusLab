-- v0.0.29 Safety incidents (INFO/WARN/CRITICAL) and project halts ("caution tape").

CREATE TABLE safety_incident (
    id                 VARCHAR(40)   NOT NULL PRIMARY KEY,
    project_id         VARCHAR(80)   NULL,
    agent_id           VARCHAR(80)   NULL,
    severity           VARCHAR(16)   NOT NULL,
    status             VARCHAR(16)   NOT NULL,
    verdict_id         VARCHAR(80)   NULL,
    rule_ids           JSON          NOT NULL,
    message            VARCHAR(2000) NOT NULL,
    recommended_action VARCHAR(1000) NOT NULL,
    resolution         VARCHAR(1000) NULL,
    created_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by         VARCHAR(80)   NOT NULL,
    updated_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by         VARCHAR(80)   NOT NULL,
    row_version        INT           NOT NULL DEFAULT 0,
    deleted            TINYINT(1)    NOT NULL DEFAULT 0,
    deleted_at         DATETIME(3)   NULL,
    deleted_by         VARCHAR(80)   NULL,
    UNIQUE KEY uk_safety_incident_verdict (verdict_id),
    INDEX idx_safety_incident_project (project_id, status, created_at),
    INDEX idx_safety_incident_status (status, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE project_halt (
    project_id   VARCHAR(80)   NOT NULL PRIMARY KEY,
    halted       TINYINT(1)    NOT NULL,
    incident_id  VARCHAR(40)   NULL,
    reason       VARCHAR(2000) NULL,
    halted_by    VARCHAR(80)   NULL,
    stopped_runs JSON          NOT NULL,
    decision_id  VARCHAR(80)   NULL,
    halted_at    DATETIME(3)   NULL,
    created_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by   VARCHAR(80)   NOT NULL,
    updated_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by   VARCHAR(80)   NOT NULL,
    row_version  INT           NOT NULL DEFAULT 0,
    deleted      TINYINT(1)    NOT NULL DEFAULT 0,
    deleted_at   DATETIME(3)   NULL,
    deleted_by   VARCHAR(80)   NULL,
    INDEX idx_project_halt_halted (halted)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
