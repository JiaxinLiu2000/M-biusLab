-- S18 Seed knowledge graph (platform manual + general skills) and the versioned skill library.

CREATE TABLE IF NOT EXISTS knowledge_seed (
    seed_id      VARCHAR(120) NOT NULL PRIMARY KEY,
    path         VARCHAR(300) NOT NULL,
    content_hash CHAR(64)     NOT NULL,
    note_id      VARCHAR(40)  NOT NULL,
    created_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by   VARCHAR(80)  NOT NULL,
    updated_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by   VARCHAR(80)  NOT NULL,
    row_version  INT          NOT NULL DEFAULT 0,
    deleted      TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at   DATETIME(3)  NULL,
    deleted_by   VARCHAR(80)  NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS skill (
    id              VARCHAR(40)   NOT NULL PRIMARY KEY,
    skill_id        VARCHAR(120)  NOT NULL,
    version         INT           NOT NULL,
    name            VARCHAR(200)  NOT NULL,
    summary         VARCHAR(2000) NOT NULL,
    when_to_use     VARCHAR(2000) NOT NULL,
    body            MEDIUMTEXT    NOT NULL,
    origin          VARCHAR(16)   NOT NULL,
    author_agent_id VARCHAR(80)   NULL,
    note_id         VARCHAR(40)   NOT NULL,
    status          VARCHAR(16)   NOT NULL,
    created_at      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by      VARCHAR(80)   NOT NULL,
    updated_at      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by      VARCHAR(80)   NOT NULL,
    row_version     INT           NOT NULL DEFAULT 0,
    deleted         TINYINT(1)    NOT NULL DEFAULT 0,
    deleted_at      DATETIME(3)   NULL,
    deleted_by      VARCHAR(80)   NULL,
    UNIQUE KEY uk_skill_version (skill_id, version),
    KEY ix_skill_note (note_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- append-only usage journal
CREATE TABLE IF NOT EXISTS skill_usage (
    id       BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    skill_id VARCHAR(120) NOT NULL,
    version  INT          NOT NULL,
    agent_id VARCHAR(80)  NOT NULL,
    success  TINYINT(1)   NOT NULL,
    ts       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY ix_skill_usage_skill (skill_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
