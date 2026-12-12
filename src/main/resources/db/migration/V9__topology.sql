-- v0.0.0 Team topology (versioned), agent messages (idempotent delivery), shared progress board.

CREATE TABLE team_topology (
    id           VARCHAR(40)  NOT NULL PRIMARY KEY,
    team_id      VARCHAR(80)  NOT NULL,
    version      INT          NOT NULL,
    parent_id    VARCHAR(40)  NULL,
    body         JSON         NOT NULL,
    state        VARCHAR(16)  NOT NULL,
    content_hash CHAR(64)     NOT NULL,
    created_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by   VARCHAR(80)  NOT NULL,
    updated_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by   VARCHAR(80)  NOT NULL,
    row_version  INT          NOT NULL DEFAULT 0,
    deleted      TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at   DATETIME(3)  NULL,
    deleted_by   VARCHAR(80)  NULL,
    UNIQUE KEY uk_topology_team_version (team_id, version),
    INDEX idx_topology_team_state (team_id, state)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE agent_message (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    message_id    VARCHAR(80)  NOT NULL,
    trace_id      VARCHAR(80)  NULL,
    from_agent_id VARCHAR(80)  NULL,
    to_agent_id   VARCHAR(80)  NULL,
    topic         VARCHAR(200) NULL,
    edge_id       VARCHAR(80)  NULL,
    payload       JSON         NOT NULL,
    status        VARCHAR(16)  NOT NULL,
    created_at    DATETIME(3)  NOT NULL,
    UNIQUE KEY uk_agent_message_id (message_id),
    INDEX idx_agent_message_to (to_agent_id, created_at),
    INDEX idx_agent_message_topic (topic, created_at),
    INDEX idx_agent_message_trace (trace_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE topology_progress (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    team_id     VARCHAR(80)  NOT NULL,
    entry_key   VARCHAR(255) NOT NULL,
    entry_value JSON         NOT NULL,
    created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by  VARCHAR(80)  NOT NULL,
    updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by  VARCHAR(80)  NOT NULL,
    row_version INT          NOT NULL DEFAULT 0,
    deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at  DATETIME(3)  NULL,
    deleted_by  VARCHAR(80)  NULL,
    UNIQUE KEY uk_progress_team_key (team_id, entry_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
