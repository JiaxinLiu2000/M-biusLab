-- S9 Task board, conversation tokens and user decisions.
-- IF NOT EXISTS keeps the script idempotent for integration tests that pre-create the tables.

CREATE TABLE IF NOT EXISTS task_item (
    id             VARCHAR(40)  NOT NULL PRIMARY KEY,
    board_id       VARCHAR(80)  NOT NULL,
    parent_id      VARCHAR(40)  NULL,
    title          VARCHAR(500) NOT NULL,
    detail         TEXT         NULL,
    status         VARCHAR(16)  NOT NULL,
    display_style  VARCHAR(16)  NOT NULL,
    replaced_by    VARCHAR(40)  NULL,
    origin         VARCHAR(24)  NOT NULL,
    owner_agent_id VARCHAR(80)  NULL,
    sort_order     INT          NOT NULL,
    archived       TINYINT(1)   NOT NULL DEFAULT 0,
    created_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by     VARCHAR(80)  NOT NULL,
    updated_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by     VARCHAR(80)  NOT NULL,
    row_version    INT          NOT NULL DEFAULT 0,
    deleted        TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at     DATETIME(3)  NULL,
    deleted_by     VARCHAR(80)  NULL,
    INDEX idx_task_board (board_id, archived, sort_order)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS task_event (
    id       BIGINT AUTO_INCREMENT PRIMARY KEY,
    task_id  VARCHAR(40)   NULL,
    board_id VARCHAR(80)   NOT NULL,
    op       VARCHAR(24)   NOT NULL,
    actor    VARCHAR(80)   NOT NULL,
    note     VARCHAR(2000) NULL,
    ts       DATETIME(3)   NOT NULL,
    INDEX idx_task_event_board (board_id, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS conversation_token (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    token           VARCHAR(80) NOT NULL,
    board_id        VARCHAR(80) NOT NULL,
    user_session_id VARCHAR(80) NOT NULL,
    issued_at       DATETIME(3) NOT NULL,
    expires_at      DATETIME(3) NOT NULL,
    revoked         TINYINT(1)  NOT NULL DEFAULT 0,
    UNIQUE KEY uk_conversation_token (token)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS user_decision (
    id           VARCHAR(40)   NOT NULL PRIMARY KEY,
    board_id     VARCHAR(80)   NOT NULL,
    requested_by VARCHAR(80)   NOT NULL,
    question     VARCHAR(4000) NOT NULL,
    options      JSON          NULL,
    context      JSON          NULL,
    status       VARCHAR(16)   NOT NULL,
    answer       VARCHAR(4000) NULL,
    answered_at  DATETIME(3)   NULL,
    created_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by   VARCHAR(80)   NOT NULL,
    updated_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by   VARCHAR(80)   NOT NULL,
    row_version  INT           NOT NULL DEFAULT 0,
    deleted      TINYINT(1)    NOT NULL DEFAULT 0,
    deleted_at   DATETIME(3)   NULL,
    deleted_by   VARCHAR(80)   NULL,
    INDEX idx_decision_status (status, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
