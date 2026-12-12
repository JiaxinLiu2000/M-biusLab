-- Researchers (who is talking), per-researcher chat history, PERSON memory pointers and the multi-computer lab.

CREATE TABLE IF NOT EXISTS researcher (
    id           VARCHAR(80)   NOT NULL PRIMARY KEY,
    display_name VARCHAR(200)  NOT NULL,
    role         VARCHAR(120)  NULL,
    description  VARCHAR(2000) NULL,
    preferences  JSON          NULL,
    last_seen_at DATETIME(3)   NULL,
    created_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by   VARCHAR(80)   NOT NULL,
    updated_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by   VARCHAR(80)   NOT NULL,
    row_version  INT           NOT NULL DEFAULT 0,
    deleted      TINYINT(1)    NOT NULL DEFAULT 0,
    deleted_at   DATETIME(3)   NULL,
    deleted_by   VARCHAR(80)   NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

INSERT IGNORE INTO researcher (id, display_name, role, description, created_by, updated_by)
VALUES ('user', 'Default researcher', 'Researcher', 'The default researcher used when a client does not identify itself.',
        'system', 'system');

-- Current PERSON memory note an agent (usually a master) keeps about a researcher; older notes are invalidated.
CREATE TABLE IF NOT EXISTS researcher_memory (
    researcher_id VARCHAR(80) NOT NULL,
    agent_id      VARCHAR(80) NOT NULL,
    note_id       VARCHAR(40) NOT NULL,
    created_at    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by    VARCHAR(80) NOT NULL,
    updated_at    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by    VARCHAR(80) NOT NULL,
    row_version   INT         NOT NULL DEFAULT 0,
    PRIMARY KEY (researcher_id, agent_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

ALTER TABLE project_message ADD COLUMN researcher_id VARCHAR(80) NULL;
CREATE INDEX idx_project_message_researcher ON project_message (project_id, researcher_id, seq);

CREATE TABLE IF NOT EXISTS lab_node (
    id                VARCHAR(40)  NOT NULL PRIMARY KEY,
    hostname          VARCHAR(255) NOT NULL,
    kind              VARCHAR(16)  NOT NULL,
    address           VARCHAR(255) NULL,
    capabilities      JSON         NULL,
    hosted_devices    JSON         NULL,
    status            VARCHAR(8)   NOT NULL,
    last_heartbeat_at DATETIME(3)  NULL,
    created_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by        VARCHAR(80)  NOT NULL,
    updated_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by        VARCHAR(80)  NOT NULL,
    row_version       INT          NOT NULL DEFAULT 0,
    deleted           TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at        DATETIME(3)  NULL,
    deleted_by        VARCHAR(80)  NULL,
    UNIQUE KEY uk_lab_node_hostname (hostname)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
