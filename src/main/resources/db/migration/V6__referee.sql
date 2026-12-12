-- v0.0.6 Referee: locked criteria, task cases (incl. held-out), evaluation aggregates, advisories.

CREATE TABLE ref_goal_spec (
    goal_id     VARCHAR(80)  NOT NULL PRIMARY KEY,
    spec_json   MEDIUMTEXT   NOT NULL,
    spec_sha    CHAR(64)     NOT NULL,
    locked_at   DATETIME(3)  NOT NULL,
    created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by  VARCHAR(80)  NOT NULL,
    updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by  VARCHAR(80)  NOT NULL,
    row_version INT          NOT NULL DEFAULT 0,
    deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at  DATETIME(3)  NULL,
    deleted_by  VARCHAR(80)  NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE ref_task_case (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    goal_id       VARCHAR(80)  NOT NULL,
    task_id       VARCHAR(120) NOT NULL,
    split         VARCHAR(16)  NOT NULL,
    category      VARCHAR(80)  NULL,
    input_json    MEDIUMTEXT   NOT NULL,
    expected_json MEDIUMTEXT   NULL,
    created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by    VARCHAR(80)  NOT NULL,
    updated_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by    VARCHAR(80)  NOT NULL,
    row_version   INT          NOT NULL DEFAULT 0,
    deleted       TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at    DATETIME(3)  NULL,
    deleted_by    VARCHAR(80)  NULL,
    UNIQUE KEY uk_ref_task (goal_id, task_id),
    INDEX idx_ref_task_split (goal_id, split, deleted, task_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE ref_evaluation (
    id               VARCHAR(80)  NOT NULL PRIMARY KEY,
    goal_id          VARCHAR(80)  NOT NULL,
    genome_id        VARCHAR(80)  NOT NULL,
    split            VARCHAR(16)  NOT NULL,
    overall          DOUBLE       NOT NULL,
    by_category_json VARCHAR(4000) NOT NULL,
    tasks            INT          NOT NULL,
    failures         INT          NOT NULL,
    cost_usd         DOUBLE       NOT NULL,
    judged_at        DATETIME(3)  NOT NULL,
    created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by       VARCHAR(80)  NOT NULL,
    updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by       VARCHAR(80)  NOT NULL,
    row_version      INT          NOT NULL DEFAULT 0,
    deleted          TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at       DATETIME(3)  NULL,
    deleted_by       VARCHAR(80)  NULL,
    INDEX idx_ref_eval_goal (goal_id, genome_id, judged_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE ref_advisory (
    id                      VARCHAR(80)   NOT NULL PRIMARY KEY,
    goal_id                 VARCHAR(80)   NOT NULL,
    genome_id               VARCHAR(80)   NULL,
    severity                VARCHAR(16)   NOT NULL,
    message                 VARCHAR(2000) NOT NULL,
    recommended_restriction VARCHAR(64)   NOT NULL,
    advised_at              DATETIME(3)   NOT NULL,
    created_at              DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by              VARCHAR(80)   NOT NULL,
    updated_at              DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by              VARCHAR(80)   NOT NULL,
    row_version             INT           NOT NULL DEFAULT 0,
    deleted                 TINYINT(1)    NOT NULL DEFAULT 0,
    deleted_at              DATETIME(3)   NULL,
    deleted_by              VARCHAR(80)   NULL,
    INDEX idx_ref_adv_goal (goal_id, deleted, advised_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
