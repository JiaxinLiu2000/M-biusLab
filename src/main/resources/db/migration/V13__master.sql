-- S10 Master agent: projects, conversation, uploads, design docs and council decisions.

CREATE TABLE IF NOT EXISTS project (
    id                 VARCHAR(40)  NOT NULL PRIMARY KEY,
    name               VARCHAR(200) NOT NULL,
    root_folder        VARCHAR(1000) NULL,
    phase              VARCHAR(16)  NOT NULL,
    goal               TEXT         NULL,
    board_id           VARCHAR(80)  NOT NULL,
    team_id            VARCHAR(80)  NULL,
    master_agent_id    VARCHAR(80)  NULL,
    approved_design_id VARCHAR(40)  NULL,
    evolution_run_id   VARCHAR(80)  NULL,
    created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by         VARCHAR(80)  NOT NULL,
    updated_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by         VARCHAR(80)  NOT NULL,
    row_version        INT          NOT NULL DEFAULT 0,
    deleted            TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at         DATETIME(3)  NULL,
    deleted_by         VARCHAR(80)  NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS project_message (
    id         VARCHAR(40) NOT NULL PRIMARY KEY,
    seq        BIGINT      NOT NULL AUTO_INCREMENT UNIQUE,
    project_id VARCHAR(40) NOT NULL,
    role       VARCHAR(16) NOT NULL,
    content    MEDIUMTEXT  NOT NULL,
    triage     VARCHAR(40) NULL,
    forwarded  TINYINT(1)  NOT NULL DEFAULT 0,
    reply_to   VARCHAR(40) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX idx_project_message (project_id, created_at),
    INDEX idx_project_message_reply (reply_to)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS project_upload (
    id             VARCHAR(40)   NOT NULL PRIMARY KEY,
    project_id     VARCHAR(40)   NOT NULL,
    file_name      VARCHAR(300)  NOT NULL,
    workspace_path VARCHAR(1000) NOT NULL,
    size_bytes     BIGINT        NOT NULL,
    sha256         CHAR(64)      NOT NULL,
    created_at     DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by     VARCHAR(80)   NOT NULL,
    updated_at     DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by     VARCHAR(80)   NOT NULL,
    row_version    INT           NOT NULL DEFAULT 0,
    deleted        TINYINT(1)    NOT NULL DEFAULT 0,
    deleted_at     DATETIME(3)   NULL,
    deleted_by     VARCHAR(80)   NULL,
    UNIQUE KEY uq_project_upload (project_id, sha256)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS design_doc (
    id          VARCHAR(40) NOT NULL PRIMARY KEY,
    project_id  VARCHAR(40) NOT NULL,
    version     INT         NOT NULL,
    body        JSON        NOT NULL,
    status      VARCHAR(16) NOT NULL,
    created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by  VARCHAR(80) NOT NULL,
    updated_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by  VARCHAR(80) NOT NULL,
    row_version INT         NOT NULL DEFAULT 0,
    deleted     TINYINT(1)  NOT NULL DEFAULT 0,
    deleted_at  DATETIME(3) NULL,
    deleted_by  VARCHAR(80) NULL,
    UNIQUE KEY uq_design_doc (project_id, version)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS council_decision (
    id          VARCHAR(40) NOT NULL PRIMARY KEY,
    project_id  VARCHAR(40) NOT NULL,
    kind        VARCHAR(40) NOT NULL,
    proposal    JSON        NOT NULL,
    rule        VARCHAR(16) NOT NULL,
    outcome     VARCHAR(16) NOT NULL,
    created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by  VARCHAR(80) NOT NULL,
    updated_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by  VARCHAR(80) NOT NULL,
    row_version INT         NOT NULL DEFAULT 0,
    deleted     TINYINT(1)  NOT NULL DEFAULT 0,
    deleted_at  DATETIME(3) NULL,
    deleted_by  VARCHAR(80) NULL,
    INDEX idx_council_project (project_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS council_vote (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    decision_id VARCHAR(40)   NOT NULL,
    member      VARCHAR(80)   NOT NULL,
    vote        VARCHAR(16)   NOT NULL,
    rationale   VARCHAR(4000) NULL,
    created_at  DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uq_council_vote (decision_id, member)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
